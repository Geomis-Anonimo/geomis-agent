package com.geomis.evolucao;

import com.geomis.common.BusinessException;
import com.geomis.segredos.CofreDeSegredos;
import com.geomis.sites.Site;
import com.geomis.sites.SiteFile;
import com.geomis.sites.SiteFileRepository;
import com.geomis.sites.SiteRepository;
import com.geomis.sites.SiteRules;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lê os sites escolhidos como referência de uma rodada do agente de código (REGRAS.md 18.2).
 * Só leitura, só sites do dono do pedido, com os segredos ocultados antes de sair do servidor.
 * O conteúdo nunca vai para log nem para o banco do pedido.
 */
@Component
public class ReferenciasSites {
    static final int MAX_SITES = 10;
    /** Por rodada, somando os sites: o mesmo limite de um site. */
    static final int MAX_CHARS = SiteRules.MAX_SITE_CHARS;

    /** arquivos vazio ou ausente = o site inteiro. */
    public record Selecao(String site, List<String> arquivos) {}

    /** referencias: o que vai para a conversa; arquivos: caminho em .referencias/ -> conteúdo mascarado. */
    public record Pacote(List<Referencia> referencias, Map<String, String> arquivos) {
        public boolean vazio() { return arquivos.isEmpty(); }
    }

    private final SiteRepository sites;
    private final SiteFileRepository files;
    private final CofreDeSegredos cofre;

    public ReferenciasSites(SiteRepository sites, SiteFileRepository files, CofreDeSegredos cofre) {
        this.sites = sites;
        this.files = files;
        this.cofre = cofre;
    }

    public Pacote montar(String dono, List<Selecao> selecao) {
        if (selecao == null || selecao.isEmpty()) return new Pacote(List.of(), Map.of());
        if (selecao.size() > MAX_SITES) throw new BusinessException("No máximo " + MAX_SITES + " sites de referência.");
        List<Referencia> referencias = new ArrayList<>();
        Map<String, String> conteudos = new LinkedHashMap<>();
        Set<String> vistos = new LinkedHashSet<>();
        long total = 0;
        for (Selecao s : selecao) {
            Site site = doDono(dono, s == null ? null : s.site());
            if (!vistos.add(site.getSlug())) throw new BusinessException("O site \"" + site.getSlug() + "\" foi escolhido duas vezes.");
            boolean inteiro = s.arquivos() == null || s.arquivos().isEmpty();
            List<SiteFile> escolhidos = escolhidos(site, inteiro ? null : s.arquivos());
            if (escolhidos.isEmpty()) throw new BusinessException("O site \"" + site.getSlug() + "\" não tem arquivos.");
            List<Referencia.Arquivo> lista = new ArrayList<>();
            for (SiteFile f : escolhidos) {
                total += f.getContent().length();
                if (total > MAX_CHARS) {
                    throw new BusinessException("Os sites de referência passam de 8 MB por rodada. Escolha menos sites ou só alguns arquivos.");
                }
                // o caminho é revalidado: nada fora de .referencias/sites/<site>/
                conteudos.put(CorePaths.REFERENCIAS + "sites/" + site.getSlug() + "/" + SiteRules.filePath(f.getPath()), f.getContent());
                lista.add(new Referencia.Arquivo(f.getPath(), f.getContent().length()));
            }
            referencias.add(new Referencia(site.getSlug(), inteiro, lista));
        }
        // duas passadas: um segredo reconhecido num arquivo também some de onde aparece solto nos anteriores
        CofreDeSegredos.Mascara mascara = cofre.somenteOcultar();
        conteudos.values().forEach(mascara::ocultar);
        conteudos.replaceAll((caminho, texto) -> mascara.ocultar(texto));
        return new Pacote(referencias, conteudos);
    }

    /** O filtro por dono do Hibernate já vale; a conferência aqui é a segunda trava. Mesma resposta nos dois casos. */
    private Site doDono(String dono, String nome) {
        String slug;
        try {
            slug = SiteRules.slug(nome);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Nome de site inválido.");
        }
        return sites.findBySlug(slug)
                .filter(s -> dono != null && dono.equalsIgnoreCase(s.getOwner()))
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Site \"" + slug + "\" não existe."));
    }

    private List<SiteFile> escolhidos(Site site, List<String> caminhos) {
        if (caminhos == null) return files.findBySiteIdOrderByPathAsc(site.getId());
        if (caminhos.size() > SiteRules.MAX_FILES) throw new BusinessException("Arquivos demais no site \"" + site.getSlug() + "\".");
        List<SiteFile> out = new ArrayList<>();
        for (String c : new LinkedHashSet<>(caminhos)) {
            String p;
            try {
                p = SiteRules.filePath(c);
            } catch (IllegalArgumentException e) {
                throw new BusinessException(e.getMessage());
            }
            out.add(files.findBySiteIdAndPath(site.getId(), p).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND,
                    "Arquivo não existe no site \"" + site.getSlug() + "\": " + p)));
        }
        return out;
    }
}
