package com.geomis.docagente;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DocNotaParagrafoTest {
    @Test
    void textoCorridoSubstituiEItensContinuamSomando() {
        String readme = "# m\n\n## Limitações conhecidas\nParágrafo velho.\n\n## Backlog / ideias\nUma\n";
        String nova = DocNotaMesclar.mesclar(readme, "## Limitações conhecidas\nParágrafo novo.\n\n## Backlog / ideias\nOutra\n", "2026-12-26", "t");
        assertFalse(nova.contains("velho"));
        assertTrue(nova.contains("Parágrafo novo."));
        assertTrue(nova.contains("Uma") && nova.contains("Outra"));
        String itens = DocNotaMesclar.mesclar("## Regras\n- a\n", "## Regras\n- b\n", "2026-12-26", "t");
        assertTrue(itens.contains("- a") && itens.contains("- b"));
    }

    @Test
    void consertaParagrafosRepetidosSoUmaVez() {
        String readme = "# m\n\n## Regras\n- a\n- b\n\n## Limitações conhecidas\nVelho.\nNovo.\n";
        String certo = DocNotaMesclar.semParagrafosRepetidos(readme);
        assertFalse(certo.contains("Velho."));
        assertTrue(certo.contains("Novo."));
        assertTrue(certo.contains("- a\n- b"));
        assertSame(certo, DocNotaMesclar.semParagrafosRepetidos(certo));
    }
}
