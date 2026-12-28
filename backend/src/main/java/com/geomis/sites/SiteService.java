package com.geomis.sites;

import com.geomis.auth.LoginRateLimiter;
import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Sites estáticos criados pelo chat. Fonte da verdade: Postgres (entra no backup).
 * Versionamento opcional no GitHub (branch "sites" do monorepo).
 * Site novo nasce com acesso "login" (só o dono vê) até o dono mudar no painel.
 */
@Service
public class SiteService {
    private static final Logger log = LoggerFactory.getLogger(SiteService.class);
    static final Duration VISITOR_TTL = Duration.ofDays(7);
    static final Duration SSO_TTL = Duration.ofSeconds(60);
    static final int MAX_VERSOES = 20;

    public enum Status { OK, NOT_FOUND, NEED_PASSWORD, NEED_LOGIN }

    /** Resultado de uma gravação: tamanhos em caracteres (antes = 0 se o arquivo é novo). */
    public record Gravacao(SiteFile arquivo, int antes, int depois) {}

    public record Resolved(Status status, String titulo, String path, String contentType, String content) {}

    private final SiteRepository sites;
    private final SiteFileRepository files;
    private final SiteSsoCodeRepository codes;
    private final SiteFileVersaoRepository versoes;
    private final SiteTokens tokens;
    private final GitHubSites github;
    private final LoginRateLimiter passwordLimiter = new LoginRateLimiter(10, Duration.ofMinutes(15), Clock.systemUTC());

    public SiteService(SiteRepository sites, SiteFileRepository files, SiteSsoCodeRepository codes,
                       SiteFileVersaoRepository versoes, GeomisProperties props) {
        this.sites = sites;
        this.files = files;
        this.codes = codes;
        this.versoes = versoes;
        this.tokens = new SiteTokens(props.jwtSecret());
        this.github = new GitHubSites(props.githubToken(), props.githubRepo(), props.githubSitesBranch());
    }

    // ---------- gestão (painel e skills) ----------

    public List<Site> list() {
        return sites.findAllByOrderByAtualizadoEmDesc();
    }

    public Site get(String slug) {
        String s = wrap(() -> SiteRules.slug(slug));
        return sites.findBySlug(s).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Site \"" + s + "\" não existe."));
    }

    @Transactional
    public Site create(String slug, String titulo) {
        String s = wrap(() -> SiteRules.slug(slug));
        if (sites.existsBySlug(s)) throw new BusinessException(HttpStatus.CONFLICT, "Já existe o site \"" + s + "\".");
        if (sites.count() >= 100) throw new BusinessException("Limite de 100 sites.");
        Site site;
        try {
            // o endereço é global (subdomínio): pode já ser de outro usuário, que este não enxerga
            site = sites.saveAndFlush(new Site(s, titulo(titulo, s)));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw new BusinessException(HttpStatus.CONFLICT, "O endereço \"" + s + "\" já está em uso.");
        }
        files.save(new SiteFile(site.getId(), "index.html", starterHtml(site.getTitulo())));
        return site;
    }

    @Transactional
    public Site rename(String slug, String titulo) {
        Site site = get(slug);
        site.setTitulo(titulo(titulo, site.getSlug()));
        return site;
    }

    @Transactional
    public void delete(String slug) {
        sites.delete(get(slug)); // arquivos saem junto (ON DELETE CASCADE)
    }

    @Transactional
    public Site setAccess(String slug, String acesso, String senha) {
        Site site = get(slug);
        switch (acesso == null ? "" : acesso) {
            case "publico", "login" -> site.setAcesso(acesso, null);
            case "senha" -> {
                if (senha == null || senha.length() < 8 || senha.length() > 200) {
                    throw new BusinessException("A senha do site precisa ter de 8 a 200 caracteres.");
                }
                site.setAcesso("senha", SiteTokens.hashPassword(senha));
            }
            default -> throw new BusinessException("Acesso deve ser publico, senha ou login.");
        }
        return site;
    }

    public List<SiteFile> files(String slug) {
        return files.findBySiteIdOrderByPathAsc(get(slug).getId());
    }

    public SiteFile readFile(String slug, String path) {
        Site site = get(slug);
        String p = wrap(() -> SiteRules.filePath(path));
        return files.findBySiteIdAndPath(site.getId(), p)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Arquivo não existe: " + p));
    }

    @Transactional
    public SiteFile writeFile(String slug, String path, String content) {
        return save(slug, path, content).arquivo();
    }

    @Transactional
    public Gravacao save(String slug, String path, String content) {
        Site site = travado(slug);
        String p = wrap(() -> SiteRules.filePath(path));
        return gravar(site, p, files.findBySiteIdAndPath(site.getId(), p).orElse(null), content == null ? "" : content);
    }

    /** Busca e substituição exata, tudo ou nada (REGRAS.md 15.2). */
    @Transactional
    public Gravacao editFile(String slug, String path, List<SiteTexto.Edicao> edicoes) {
        Site site = travado(slug);
        String p = wrap(() -> SiteRules.filePath(path));
        SiteFile f = existente(site, p);
        String novo = wrap(() -> SiteTexto.editar(f.getContent(), edicoes));
        return gravar(site, p, f, novo);
    }

    /** Versões anteriores de um arquivo, da mais nova para a mais antiga (vale também para arquivo apagado). */
    public List<SiteFileVersaoRepository.Resumo> versions(String slug, String path) {
        Site site = get(slug);
        return versoes.resumos(site.getId(), wrap(() -> SiteRules.filePath(path)));
    }

    /** Volta o arquivo ao conteúdo de uma versão; o atual vira mais uma versão. */
    @Transactional
    public Gravacao restoreVersion(String slug, String path, Long versao) {
        Site site = travado(slug);
        String p = wrap(() -> SiteRules.filePath(path));
        SiteFileVersao v = versao == null ? null : versoes.findByIdAndSiteIdAndPath(versao, site.getId(), p).orElse(null);
        if (v == null) throw new BusinessException(HttpStatus.NOT_FOUND, "Essa versão não existe para " + p + ".");
        return gravar(site, p, files.findBySiteIdAndPath(site.getId(), p).orElse(null), v.getContent());
    }

    private Gravacao gravar(Site site, String p, SiteFile f, String c) {
        if (c.length() > SiteRules.MAX_FILE_CHARS) throw new BusinessException("Arquivo maior que 512 KB.");
        int antes = f == null ? 0 : f.getContent().length();
        if (files.totalChars(site.getId()) - antes + c.length() > SiteRules.MAX_SITE_CHARS) {
            throw new BusinessException("O site passaria de 8 MB.");
        }
        if (f == null) {
            if (files.countBySiteId(site.getId()) >= SiteRules.MAX_FILES) throw new BusinessException("Limite de 200 arquivos por site.");
            f = new SiteFile(site.getId(), p, c);
        } else {
            if (!f.getContent().equals(c)) guardarVersao(f);
            f.setContent(c);
        }
        site.touch();
        return new Gravacao(files.save(f), antes, c.length());
    }

    private void guardarVersao(SiteFile f) {
        versoes.save(new SiteFileVersao(f.getSiteId(), f.getPath(), f.getContent()));
        List<SiteFileVersaoRepository.Resumo> todas = versoes.resumos(f.getSiteId(), f.getPath());
        if (todas.size() > MAX_VERSOES) {
            versoes.deleteAllById(todas.subList(MAX_VERSOES, todas.size()).stream().map(SiteFileVersaoRepository.Resumo::getId).toList());
        }
    }

    @Transactional
    public void deleteFile(String slug, String path) {
        Site site = travado(slug);
        String p = wrap(() -> SiteRules.filePath(path));
        SiteFile f = existente(site, p);
        guardarVersao(f);
        files.delete(f);
        site.touch();
    }

    private Site travado(String slug) {
        Site site = get(slug);
        sites.travar(site.getId());
        return site;
    }

    private SiteFile existente(Site site, String p) {
        return files.findBySiteIdAndPath(site.getId(), p)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Arquivo não existe: " + p));
    }

    public boolean githubConfigured() {
        return github.configured();
    }

    /** Commit do estado atual na branch de sites do monorepo. */
    public String saveVersion(String slug, String message) {
        if (!github.configured()) {
            throw new BusinessException("Versionamento no GitHub não configurado (GITHUB_TOKEN e GITHUB_REPO).");
        }
        Site site = get(slug);
        Map<String, String> content = new LinkedHashMap<>();
        for (SiteFile f : files.findBySiteIdOrderByPathAsc(site.getId())) content.put(f.getPath(), f.getContent());
        String msg = "site(" + site.getSlug() + "): " + (message == null || message.isBlank() ? "nova versão" : message.trim());
        try {
            String sha = github.sync(site.getSlug(), content, msg.length() > 200 ? msg.substring(0, 200) : msg);
            markSynced(site.getId(), sha);
            return sha;
        } catch (Exception e) {
            log.warn("Falha ao versionar site {}: {}", site.getSlug(), e.getMessage());
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui salvar no GitHub: " + e.getMessage());
        }
    }

    @Transactional
    void markSynced(Long id, String sha) {
        sites.findById(id).ifPresent(s -> { s.synced(sha); sites.save(s); });
    }

    // ---------- servir (chamado pelo web, com X-Service-Token) ----------

    public Resolved resolve(String slug, String requestPath, String visitorToken) {
        Optional<Site> opt = findSlug(slug);
        if (opt.isEmpty()) return new Resolved(Status.NOT_FOUND, null, null, null, null);
        Site site = opt.get();
        if (!"publico".equals(site.getAcesso()) && !tokens.valid(visitorToken, site.getSlug(), site.getAcessoVersao(), Instant.now())) {
            return new Resolved("senha".equals(site.getAcesso()) ? Status.NEED_PASSWORD : Status.NEED_LOGIN, site.getTitulo(), null, null, null);
        }
        List<String> candidates;
        try {
            candidates = SiteRules.candidates(requestPath);
        } catch (IllegalArgumentException e) {
            return new Resolved(Status.NOT_FOUND, site.getTitulo(), null, null, null);
        }
        for (String c : candidates) {
            String p;
            try {
                p = SiteRules.filePath(c);
            } catch (IllegalArgumentException e) {
                continue;
            }
            Optional<SiteFile> f = files.findBySiteIdAndPath(site.getId(), p);
            if (f.isPresent()) return new Resolved(Status.OK, site.getTitulo(), p, SiteRules.contentType(p), f.get().getContent());
        }
        return new Resolved(Status.NOT_FOUND, site.getTitulo(), null, null, null);
    }

    /** Senha certa -> token de visitante (7 dias). Força bruta: 10 erros em 15 min bloqueiam o site. */
    public Optional<String> loginWithPassword(String slug, String senha) {
        Optional<Site> opt = findSlug(slug);
        if (opt.isEmpty() || !"senha".equals(opt.get().getAcesso())) return Optional.empty();
        Site site = opt.get();
        String key = "site:" + site.getSlug();
        if (passwordLimiter.isBlocked(key)) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas tentativas. Tente de novo mais tarde.");
        if (!SiteTokens.checkPassword(senha == null ? "" : senha, site.getSenhaHash())) {
            passwordLimiter.recordFailure(key);
            return Optional.empty();
        }
        passwordLimiter.reset(key);
        return Optional.of(tokens.issue(site.getSlug(), site.getAcessoVersao(), Instant.now().plus(VISITOR_TTL)));
    }

    /** Painel (dono logado) pede um código de uso único para entrar num site "login". */
    @Transactional
    public String issueSsoCode(String slug) {
        Site site = get(slug);
        String code = SiteTokens.newCode();
        codes.save(new SiteSsoCode(SiteTokens.sha256(code), site.getId(), OffsetDateTime.now().plus(SSO_TTL)));
        return code;
    }

    /** O site troca o código por um token de visitante. O código é apagado no primeiro uso. */
    @Transactional
    public Optional<String> exchangeSsoCode(String slug, String code) {
        if (code == null || code.length() > 100) return Optional.empty();
        Optional<SiteSsoCode> c = codes.findById(SiteTokens.sha256(code));
        if (c.isEmpty()) return Optional.empty();
        codes.delete(c.get());
        Optional<Site> site = findSlug(slug);
        if (site.isEmpty() || !site.get().getId().equals(c.get().getSiteId()) || c.get().getExpiresAt().isBefore(OffsetDateTime.now())) {
            return Optional.empty();
        }
        return Optional.of(tokens.issue(site.get().getSlug(), site.get().getAcessoVersao(), Instant.now().plus(VISITOR_TTL)));
    }

    @Scheduled(fixedDelay = 600_000)
    @Transactional
    public void purgeCodes() {
        codes.purge(OffsetDateTime.now());
    }

    private Optional<Site> findSlug(String slug) {
        try {
            return sites.findBySlug(SiteRules.slug(slug));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String titulo(String titulo, String slug) {
        String t = titulo == null || titulo.isBlank() ? slug : titulo.trim();
        return t.length() > 120 ? t.substring(0, 120) : t;
    }

    static String starterHtml(String titulo) {
        String t = titulo.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        return "<!DOCTYPE html>\n<html lang=\"pt-BR\">\n<head>\n<meta charset=\"utf-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>" + t + "</title>\n"
                + "<style>body{font-family:system-ui,sans-serif;margin:0;display:grid;place-items:center;min-height:100vh;"
                + "background:#08142A;color:#E8EEF8}h1{font-weight:600}</style>\n</head>\n<body>\n<h1>" + t
                + "</h1>\n</body>\n</html>\n";
    }

    private static <T> T wrap(Supplier<T> s) {
        try {
            return s.get();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }
}
