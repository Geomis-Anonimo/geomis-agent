package com.geomis.tools;

import com.geomis.segredos.CofreDeSegredos;
import com.geomis.sites.SiteFile;
import com.geomis.sites.SiteService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** O que o modelo recebe das ferramentas de arquivo de site. */
class SiteSkillsTest {
    final ModuleSkills modulo = new ModuleSkills();
    final SiteService sites = mock(SiteService.class);
    final InternalSkill.Context ctx = new InternalSkill.Context("c1", "web");
    final CofreDeSegredos cofre = mock(CofreDeSegredos.class);

    private void arquivo(String conteudo) {
        CofreDeSegredos.Mascara m = mock(CofreDeSegredos.Mascara.class);
        when(m.ocultar(anyString())).thenAnswer(i -> i.getArgument(0));
        when(cofre.abrir("c1")).thenReturn(m);
        when(sites.readFile("s", "a.html")).thenReturn(new SiteFile(1L, "a.html", conteudo));
    }

    @Test
    void leituraEmPartesDizDeOndeContinuar() {
        arquivo("a".repeat(36_000));
        var ler = modulo.lerArquivoSiteSkill(sites, cofre);
        String r = ler.run(Map.of("nome", "s", "caminho", "a.html"), ctx);
        assertTrue(r.startsWith("a.html · caracteres 0–18000 de 36000"), r.substring(0, 60));
        assertTrue(r.endsWith("inicio=18000]"));
        assertTrue(r.length() < ToolResults.MAX_CHARS);
        assertTrue(ler.run(Map.of("nome", "s", "caminho", "a.html", "inicio", 18_000), ctx).endsWith("[fim do arquivo]"));
        arquivo("curto");
        assertEquals("curto", ler.run(Map.of("nome", "s", "caminho", "a.html"), ctx));
    }

    @Test
    void salvarAvisaQuandoEncolheMaisDe30PorCento() {
        var salvar = modulo.salvarArquivoSiteSkill(sites);
        var f = new SiteFile(1L, "a.html", "");
        Map<String, Object> args = Map.of("nome", "s", "caminho", "a.html", "conteudo", "x");
        when(sites.save("s", "a.html", "x")).thenReturn(new SiteService.Gravacao(f, 1000, 700));
        assertFalse(salvar.run(args, ctx).contains("ATENÇÃO"), "exatamente 30% não avisa");
        when(sites.save("s", "a.html", "x")).thenReturn(new SiteService.Gravacao(f, 1000, 600));
        assertTrue(salvar.run(args, ctx).contains("encolheu 40% (de 1000 para 600"));
        when(sites.save("s", "a.html", "x")).thenReturn(new SiteService.Gravacao(f, 0, 0));
        assertFalse(salvar.run(args, ctx).contains("ATENÇÃO"));
    }

    @Test
    void edicaoLevaAListaEInformaOsTamanhos() {
        var f = new SiteFile(1L, "a.html", "");
        when(sites.editFile(eq("s"), eq("a.html"), any())).thenReturn(new SiteService.Gravacao(f, 10, 12));
        String r = modulo.editarArquivoSiteSkill(sites).run(Map.of("nome", "s", "caminho", "a.html", "edicoes",
                List.of(Map.of("trecho_atual", "a", "trecho_novo", "b"), Map.of("trecho_atual", "c", "trecho_novo", ""))), ctx);
        assertTrue(r.contains("2 edição(ões)") && r.contains("antes: 10, depois: 12"), r);
    }

    @Test
    void restaurarPedeAprovacao() {
        assertEquals(ToolPolicy.ASK, modulo.restaurarArquivoSiteSkill(sites).defaultPermission());
    }
}
