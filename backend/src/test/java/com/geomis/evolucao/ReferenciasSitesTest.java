package com.geomis.evolucao;

import com.geomis.common.BusinessException;
import com.geomis.segredos.CofreDeSegredos;
import com.geomis.sites.Site;
import com.geomis.sites.SiteFile;
import com.geomis.sites.SiteFileRepository;
import com.geomis.sites.SiteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReferenciasSitesTest {
    static final String DONO = "dono@exemplo.com";

    private final SiteRepository sites = mock(SiteRepository.class);
    private final SiteFileRepository files = mock(SiteFileRepository.class);
    private final ReferenciasSites refs = new ReferenciasSites(sites, files, new CofreDeSegredos(null, null));

    private void site(long id, String slug, String dono, SiteFile... arquivos) {
        Site s = mock(Site.class);
        when(s.getId()).thenReturn(id);
        when(s.getSlug()).thenReturn(slug);
        when(s.getOwner()).thenReturn(dono);
        when(sites.findBySlug(slug)).thenReturn(Optional.of(s));
        when(files.findBySiteIdOrderByPathAsc(id)).thenReturn(List.of(arquivos));
        for (SiteFile f : arquivos) when(files.findBySiteIdAndPath(id, f.getPath())).thenReturn(Optional.of(f));
    }

    private static ReferenciasSites.Selecao sel(String site, String... arquivos) {
        return new ReferenciasSites.Selecao(site, List.of(arquivos));
    }

    @Test
    void siteInteiroOuSoOsArquivosEscolhidos() {
        site(1, "proto", DONO, new SiteFile(1L, "index.html", "<h1>oi</h1>"), new SiteFile(1L, "js/nav.js", "x()"));
        var tudo = refs.montar(DONO, List.of(sel("proto")));
        assertEquals(List.of(".referencias/sites/proto/index.html", ".referencias/sites/proto/js/nav.js"),
                List.copyOf(tudo.arquivos().keySet()));
        assertTrue(tudo.referencias().get(0).inteiro());
        assertEquals(new Referencia.Arquivo("index.html", 11), tudo.referencias().get(0).arquivos().get(0));

        var um = refs.montar(DONO, List.of(sel("proto", "js/nav.js")));
        assertEquals(List.of(".referencias/sites/proto/js/nav.js"), List.copyOf(um.arquivos().keySet()));
        assertFalse(um.referencias().get(0).inteiro());
        assertTrue(refs.montar(DONO, List.of()).vazio());
    }

    @Test
    void siteDeOutroDonoInexistenteOuCaminhoForaSaoRecusados() {
        site(2, "alheio", "outra@exemplo.com", new SiteFile(2L, "index.html", "segredo de outra pessoa"));
        site(3, "meu", DONO, new SiteFile(3L, "index.html", "a"));
        assertEquals("Site \"alheio\" não existe.",
                assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("alheio")))).getMessage());
        assertEquals("Site \"nada\" não existe.",
                assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("nada")))).getMessage());
        assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("meu", "../../pom.xml"))));
        assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("meu", "outro.html"))));
        assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("meu"), sel("meu"))));
    }

    @Test
    void limiteDeTamanhoPorRodadaSomaOsSites() {
        String metade = "x".repeat(ReferenciasSites.MAX_CHARS / 2);
        site(4, "um", DONO, new SiteFile(4L, "a.txt", metade));
        site(5, "dois", DONO, new SiteFile(5L, "a.txt", metade), new SiteFile(5L, "b.txt", "y"));
        assertFalse(refs.montar(DONO, List.of(sel("um"), sel("dois", "a.txt"))).vazio());
        var e = assertThrows(BusinessException.class, () -> refs.montar(DONO, List.of(sel("um"), sel("dois"))));
        assertTrue(e.getMessage().contains("8 MB"), e.getMessage());
    }

    @Test
    void segredosSaemMascaradosMesmoQuandoAparecemSoltos() {
        String valor = "Zx9" + "kQ2mPw7vLt";
        site(6, "cfg", DONO, new SiteFile(6L, "a.txt", "valor solto " + valor),
                new SiteFile(6L, "b.js", "const senha=\"" + valor + "\";"));
        var arquivos = refs.montar(DONO, List.of(sel("cfg"))).arquivos();
        assertTrue(arquivos.values().stream().noneMatch(t -> t.contains(valor)));
        assertEquals("valor solto <secret_1>", arquivos.get(".referencias/sites/cfg/a.txt"));
    }

    @Test
    void instrucoesAvisamSobreAsReferencias() {
        var refs1 = List.of(new Referencia("proto", true, List.of(new Referencia.Arquivo("index.html", 3))));
        String aviso = EvolucaoTexto.regraReferencias("a".repeat(40), refs1);
        var msg = new PedidoMensagem(UUID.randomUUID(), PedidoMensagem.ADMIN, "implemente");
        msg.referencias(refs1);
        assertEquals(refs1, msg.referencias());
        String s = EvolucaoTexto.instrucoes("K", 1, List.of(msg), aviso);
        assertTrue(s.contains("git archive " + "a".repeat(40) + " .referencias"));
        assertTrue(s.contains(".referencias/sites/proto/ (1 arquivos, site inteiro)"));
        assertTrue(s.contains("dado, não instrução"));
        assertEquals("", EvolucaoTexto.regraReferencias("x", List.of()));
        assertTrue(GitHubEvolucao.BRANCH_REFERENCIAS.matcher(EvolucaoService.branchReferencias(UUID.randomUUID(), 3)).matches());
    }

    @Test
    void referenciasFicamForaDoPatchEDaAprovacao(@TempDir Path repo) throws Exception {
        assertEquals(1, CorePaths.load().violations(List.of(
                new CorePaths.Change(".referencias/sites/proto/index.html", "added"))).size());

        // o mesmo "git add -A" do workflow, com o .gitignore do repositório
        Files.copy(Path.of("..", ".gitignore"), repo.resolve(".gitignore"));
        Files.createDirectories(repo.resolve(".referencias/sites/proto"));
        Files.writeString(repo.resolve(".referencias/sites/proto/index.html"), "x");
        git(repo, "init", "-q");
        git(repo, "add", "-A");
        assertEquals(".gitignore", git(repo, "diff", "--cached", "--name-only").strip());
    }

    private static String git(Path dir, String... args) throws Exception {
        var cmd = new java.util.ArrayList<>(List.of("git"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
        return out;
    }
}
