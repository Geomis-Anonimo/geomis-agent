package com.geomis.tarefas;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DocBoardMapTest {

    static final List<String> PASTAS = List.of(
            "GAC", "GAC/guardian", "GAC/guardian/dailies", "GAC/guardian/infra", "GAC/guardian/processos",
            "GAC/guardian/projects", "GAC/guardian/projects/mercado-pago", "GAC/guardian/projects/guardian_whatsapp",
            "GAC/pld", "GAC/shared", "GAC/tela-web",
            "Geomis Techonologies", "Geomis Techonologies/notas",
            "Vazia");
    static final List<String> ARQUIVOS = List.of(
            "GAC/INDEX.md", "GAC/README.md", "GAC/contatos.json",
            "GAC/guardian/processos/deploy-gmud.md", "GAC/guardian/projects/mercado-pago/README.md",
            "Geomis Techonologies/notas/a.md");

    DocBoardMap.Mapa mapa = DocBoardMap.ler(PASTAS, ARQUIVOS);

    @Test
    void pastaDaRaizEhEmpresa() {
        assertEquals(List.of("GAC", "Geomis Techonologies", "Vazia"),
                mapa.empresas().stream().map(DocBoardMap.EmpresaPasta::pasta).toList());
    }

    @Test
    void todaSubpastaDaEmpresaOrganizadaViraTime() {
        assertEquals(List.of("GAC/guardian", "GAC/pld", "GAC/shared", "GAC/tela-web"),
                mapa.times().stream().filter(t -> t.empresaPasta().equals("GAC")).map(DocBoardMap.TimePasta::pasta).toList());
    }

    @Test
    void projetosSaoAsPastasDentroDeProjects() {
        assertEquals(2, mapa.projetos().size());
        var mp = mapa.projetos().stream().filter(p -> p.nome().equals("mercado-pago")).findFirst().orElseThrow();
        assertEquals("GAC/guardian", mp.timePasta());
        assertEquals("GAC/guardian/projects/mercado-pago/README.md", mp.readme());
        var wa = mapa.projetos().stream().filter(p -> p.nome().equals("guardian_whatsapp")).findFirst().orElseThrow();
        assertNull(wa.readme());
    }

    @Test
    void pastaAvulsaViraEmpresaComTimeGeral() {
        var geomis = mapa.times().stream().filter(t -> t.empresaPasta().equals("Geomis Techonologies")).toList();
        assertEquals(1, geomis.size());
        assertEquals(DocBoardMap.GERAL, geomis.get(0).nome());
        assertEquals("Geomis Techonologies", geomis.get(0).pasta());
        var vazia = mapa.times().stream().filter(t -> t.empresaPasta().equals("Vazia")).toList();
        assertEquals(DocBoardMap.GERAL, vazia.get(0).nome());
    }

    @Test
    void slugDoNomeDaPasta() {
        assertEquals("geomis-techonologies", DocBoardMap.slug("Geomis Techonologies"));
        assertEquals("migracao-cnpj", DocBoardMap.slug("Migração  CNPJ"));
        assertEquals("guardian_whatsapp", DocBoardMap.slug("guardian_whatsapp"));
        assertEquals("pasta", DocBoardMap.slug("###"));
        assertTrue(DocBoardMap.slug("x".repeat(80)).length() <= 60);
    }

    @Test
    void slugUnicoUsaAlternativaENumero() {
        assertEquals("geral", BoardSync.unico("geral", "geral-gac", s -> false));
        assertEquals("geral-gac", BoardSync.unico("geral", "geral-gac", s -> s.equals("geral")));
        assertEquals("geral-2", BoardSync.unico("geral", "geral-gac", s -> s.equals("geral") || s.equals("geral-gac")));
    }
}
