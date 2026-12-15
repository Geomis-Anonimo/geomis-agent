package com.geomis.docs;

import com.geomis.usuarios.Atual;
import com.geomis.common.BusinessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

/** Documentos migrados para a VPS (árvore estilo VS Code). Guardados no Postgres: entram no backup. */
@Service
public class DocService {
    public static final int MAX_FILES = 5000;
    public static final int MAX_IMPORT_BATCH = 200;

    public record ImportFile(String path, String content) {}
    public record ImportResult(int created, int updated, List<String> skipped) {}
    public record SearchHit(String path, String snippet) {}

    public static final int MAX_VERSOES = 50;
    static final String TRAVADA = "Esta área é mantida pelo agente (Documentos › Sistema): não dá para editar, criar, renomear, mover nem apagar por aqui.";

    public record Versao(Long id, java.time.OffsetDateTime criadaEm, int bytes) {}

    private final DocNodeRepository repo;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final DocVersaoRepository versoes;

    public DocService(DocNodeRepository repo, org.springframework.context.ApplicationEventPublisher events, DocVersaoRepository versoes) {
        this.repo = repo;
        this.events = events;
        this.versoes = versoes;
    }

    /** O nome "Sistema" é reservado na raiz: tudo nele é travado para o dono (tela, API, importação e skills de mover/apagar). */
    private static void exigirLivre(String path) {
        if (AreaAgente.reservado(path)) throw new BusinessException(HttpStatus.FORBIDDEN, TRAVADA);
    }

    public List<DocEntry> tree() {
        return repo.tree();
    }

    /** Avisos do padrão de pastas para criar este caminho (DocPattern). Caminho que já existe não gera aviso. */
    public List<String> avisos(String rawPath, boolean folder) {
        String path = path(rawPath);
        return repo.existsByPath(path) ? List.of() : DocPattern.avisos(path, folder);
    }

    public DocNode read(String rawPath) {
        String path = path(rawPath);
        DocNode n = repo.findByPath(path).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Documento não encontrado: " + path));
        if (n.isFolder()) throw new BusinessException("É uma pasta: " + path);
        return n;
    }

    /** Gravação do dono (tela e API): a área do agente é recusada. */
    @Transactional
    public DocNode write(String rawPath, String content) {
        String path = path(rawPath);
        exigirLivre(path);
        return gravar(path, content);
    }

    /**
     * Gravação do agente (skill salvar_doc, rodada do sistema). Fora da área reservada é igual à do dono. Dentro dela só
     * entra o README.md do índice ou de um módulo; o conteúdo anterior vira uma versão (restaurável).
     */
    @Transactional
    public DocNode writeAgente(String rawPath, String content) {
        String path = path(rawPath);
        if (AreaAgente.reservado(path) && !AreaAgente.readmeGravavel(path)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "Na área mantida pelo agente só se grava " + AreaAgente.INDICE
                    + " ou " + AreaAgente.PROJETOS + "/<modulo>/README.md (módulo: minúsculas, números e hífen).");
        }
        return gravar(path, content);
    }

    private DocNode gravar(String path, String content) {
        if (!DocPaths.isTextFile(path)) throw new BusinessException("Só arquivos de texto (.md, .txt, .json, .yaml…).");
        String c = content == null ? "" : content;
        if (c.getBytes(StandardCharsets.UTF_8).length > DocPaths.MAX_FILE_BYTES) throw new BusinessException("Arquivo maior que 1 MB.");
        DocNode n = repo.findByPath(path).orElse(null);
        if (n != null && n.isFolder()) throw new BusinessException("Já existe uma pasta com esse nome.");
        if (n == null) {
            if (repo.countByFolderFalse() >= MAX_FILES) throw new BusinessException("Limite de " + MAX_FILES + " documentos.");
            ensureFolders(path);
            events.publishEvent(new DocsChanged(Atual.email())); // arquivo novo (ex.: README de projeto)
            n = new DocNode(path, false);
        }
        if (AreaAgente.naArea(path) && n.getId() != null && !c.equals(n.getContent() == null ? "" : n.getContent())) guardarVersao(n);
        n.setContent(c);
        return repo.save(n);
    }

    private void guardarVersao(DocNode n) {
        versoes.save(new DocVersao(n.getPath(), n.getContent() == null ? "" : n.getContent()));
        List<DocVersao> todas = versoes.findByPathOrderByIdDesc(n.getPath());
        if (todas.size() > MAX_VERSOES) versoes.deleteAll(todas.subList(MAX_VERSOES, todas.size()));
    }

    /** Versões anteriores de um arquivo da área do agente, da mais nova para a mais antiga. */
    public List<Versao> versoes(String rawPath) {
        String path = path(rawPath);
        return versoes.findByPathOrderByIdDesc(path).stream()
                .map(v -> new Versao(v.getId(), v.getCreatedAt(), v.getSizeBytes())).toList();
    }

    /** Restaura uma versão anterior (o conteúdo atual vira mais uma versão). Só o agente chama, a pedido do dono. */
    @Transactional
    public DocNode restaurar(String rawPath, Long versaoId) {
        String path = path(rawPath);
        DocVersao v = versoes.findByIdAndPath(versaoId == null ? -1L : versaoId, path)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Versão não encontrada para " + path + "."));
        return writeAgente(path, v.getContent());
    }

    @Transactional
    public DocNode mkdir(String rawPath) {
        String path = path(rawPath);
        exigirLivre(path);
        return criarPasta(path);
    }

    /** Pasta criada pelo core (área do agente). */
    @Transactional
    public DocNode criarPastaDoSistema(String rawPath) {
        return criarPasta(path(rawPath));
    }

    private DocNode criarPasta(String path) {
        if (repo.existsByPath(path)) throw new BusinessException(HttpStatus.CONFLICT, "Já existe: " + path);
        ensureFolders(path + "/x");
        events.publishEvent(new DocsChanged(Atual.email()));
        return repo.findByPath(path).orElseThrow();
    }

    @Transactional
    public int delete(String rawPath) {
        String path = path(rawPath);
        exigirLivre(path);
        List<DocNode> nodes = repo.subtree(path);
        if (nodes.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado: " + path);
        repo.deleteAll(nodes);
        events.publishEvent(new DocsChanged(Atual.email()));
        return nodes.size();
    }

    /** Apaga sem a trava: só o core usa (troca dos modelos criados por ele e limpeza de pasta vazia da migração). */
    @Transactional
    public int apagarDoSistema(String rawPath) {
        String path = path(rawPath);
        List<DocNode> nodes = repo.subtree(path);
        repo.deleteAll(nodes);
        events.publishEvent(new DocsChanged(Atual.email()));
        return nodes.size();
    }

    /** Renomeia ou move um arquivo ou pasta inteira. */
    @Transactional
    public void move(String rawFrom, String rawTo) {
        String from = path(rawFrom);
        String to = path(rawTo);
        exigirLivre(from);
        exigirLivre(to);
        mover(from, to);
    }

    /** Mesmo fluxo da tela, sem a trava: só o core usa (migração da pasta da rodada 1 para a área do agente). */
    @Transactional
    public void moverDoSistema(String rawFrom, String rawTo) {
        mover(path(rawFrom), path(rawTo));
    }

    private void mover(String from, String to) {
        if (to.equals(from) || to.startsWith(from + "/")) throw new BusinessException("Destino inválido.");
        if (repo.existsByPath(to)) throw new BusinessException(HttpStatus.CONFLICT, "Já existe: " + to);
        List<DocNode> nodes = repo.subtree(from);
        if (nodes.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado: " + from);
        ensureFolders(to);
        for (DocNode n : nodes) n.setPath(to + n.getPath().substring(from.length()));
        for (DocVersao v : versoes.findByPathStartingWith(from)) { // o histórico de versões acompanha o arquivo
            if (v.getPath().equals(from) || v.getPath().startsWith(from + "/")) v.setPath(to + v.getPath().substring(from.length()));
        }
        // síncrono, na mesma transação: vínculos do board (time, projeto, tarefa, lembrete) acompanham o caminho novo
        events.publishEvent(new DocsMoved(Atual.email(), from, to));
        events.publishEvent(new DocsChanged(Atual.email()));
    }

    public List<SearchHit> search(String q, int limit) {
        String query = q == null ? "" : q.trim();
        if (query.length() < 2) return List.of();
        String esc = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return repo.search(esc.length() > 100 ? esc.substring(0, 100) : esc, PageRequest.of(0, Math.min(Math.max(limit, 1), 50)))
                .stream().map(n -> new SearchHit(n.getPath(), snippet(n.getContent(), query))).toList();
    }

    @Transactional
    public ImportResult importBatch(List<ImportFile> files, String prefix) {
        if (files == null || files.isEmpty()) return new ImportResult(0, 0, List.of());
        if (files.size() > MAX_IMPORT_BATCH) throw new BusinessException("Envie no máximo " + MAX_IMPORT_BATCH + " arquivos por vez.");
        String base = prefix == null || prefix.isBlank() ? "" : path(prefix) + "/";
        int created = 0;
        int updated = 0;
        List<String> skipped = new java.util.ArrayList<>();
        for (ImportFile f : files) {
            try {
                String p = DocPaths.normalize(base + (f.path() == null ? "" : f.path()));
                exigirLivre(p);
                if (!DocPaths.isTextFile(p)) { skipped.add(f.path() + " (não é texto)"); continue; }
                boolean exists = repo.existsByPath(p);
                write(p, f.content());
                if (exists) updated++; else created++;
            } catch (IllegalArgumentException | BusinessException e) {
                skipped.add(f.path() + " (" + e.getMessage() + ")");
            }
        }
        return new ImportResult(created, updated, skipped);
    }

    private void ensureFolders(String filePath) {
        for (String folder : DocPaths.ancestors(filePath)) {
            DocNode existing = repo.findByPath(folder).orElse(null);
            if (existing == null) repo.save(new DocNode(folder, true));
            else if (!existing.isFolder()) throw new BusinessException("\"" + folder + "\" é um arquivo, não uma pasta.");
        }
    }

    static String snippet(String content, String q) {
        if (content == null) return "";
        int i = content.toLowerCase().indexOf(q.toLowerCase());
        if (i < 0) return content.substring(0, Math.min(160, content.length())).replaceAll("\\s+", " ");
        int start = Math.max(0, i - 60);
        int end = Math.min(content.length(), i + q.length() + 100);
        return (start > 0 ? "…" : "") + content.substring(start, end).replaceAll("\\s+", " ") + (end < content.length() ? "…" : "");
    }

    private static String path(String raw) {
        return wrap(() -> DocPaths.normalize(raw));
    }

    private static <T> T wrap(Supplier<T> s) {
        try {
            return s.get();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }
}
