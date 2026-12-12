package com.geomis.docs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DocPatternTest {

    @Test
    void caminhosDoModeloNaoTemAviso() {
        assertTrue(DocPattern.avisos("GAC", true).isEmpty());
        assertTrue(DocPattern.avisos("Geomis Techonologies", true).isEmpty()); // nome da empresa é livre
        assertTrue(DocPattern.avisos("GAC/INDEX.md", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/contatos.json", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/guardian/dailies/2026-12-12-daily.md", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/guardian/dailies/README.md", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/guardian/projects/mercado-pago/README.md", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/guardian/projects/mercado-pago/reunioes/2026-12-10-kickoff.md", false).isEmpty());
        assertTrue(DocPattern.avisos("GAC/guardian/processos/deploy-gmud.md", false).isEmpty());
        assertTrue(DocPattern.avisos("README.md", false).isEmpty());
    }

    @Test
    void nomeComEspacoOuMaiusculaAvisaESugere() {
        var a = DocPattern.avisos("GAC/Tela Web", true);
        assertEquals(1, a.size());
        assertTrue(a.get(0).contains("tela-web"));
        assertTrue(DocPattern.avisos("GAC/guardian/projects/Migração CNPJ/README.md", false).get(0).contains("migracao-cnpj"));
    }

    @Test
    void arquivoSoltoNaRaiz() {
        assertEquals(1, DocPattern.avisos("notas.md", false).size());
    }

    @Test
    void dailyEAtaComDataNoNome() {
        assertFalse(DocPattern.avisos("GAC/guardian/dailies/daily-hoje.md", false).isEmpty());
        assertFalse(DocPattern.avisos("GAC/guardian/projects/x/reunioes/kickoff.md", false).isEmpty());
    }

    @Test
    void arquivoDiretoEmProjects() {
        assertFalse(DocPattern.avisos("GAC/guardian/projects/notas.md", false).isEmpty());
    }
}
