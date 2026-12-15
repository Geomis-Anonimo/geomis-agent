package com.geomis.docagente;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocNotaMesclarTest {
    private static final String README = """
            # documentos

            ## O que faz hoje
            Pastas e arquivos.

            ## Regras
            -

            ## Limitações conhecidas
            - Sem busca por conteúdo

            ## Backlog / ideias
            -

            ## Estado atual
            Versão antiga.

            ## Histórico
            - (sem entradas ainda)
            """;
    private static final String NOTA = """
            ## Estado atual
            Renomear funciona no celular.

            ## Histórico
            Lápis de renomear no celular.

            ## Limitações conhecidas
            - Sem busca por conteúdo
            - Sem desfazer
            """;

    @Test
    void substituiEstadoAcrescentaHistoricoESoLinhasNovas() {
        String r = DocNotaMesclar.mesclar(README, NOTA, "2026-12-15", "Renomear no celular");
        assertTrue(r.contains("## Estado atual\nRenomear funciona no celular."));
        assertFalse(r.contains("Versão antiga"));
        assertTrue(r.contains("- 2026-12-15 — Renomear no celular: Lápis de renomear no celular."));
        assertFalse(r.contains("(sem entradas ainda)"));
        assertEquals(1, r.split("Sem busca por conteúdo", -1).length - 1);
        assertTrue(r.contains("- Sem desfazer"));
        assertTrue(r.contains("Pastas e arquivos."));
    }

    @Test
    void rodarDuasVezesNaoDuplica() {
        String um = DocNotaMesclar.mesclar(README, NOTA, "2026-12-15", "Renomear no celular");
        String dois = DocNotaMesclar.mesclar(um, NOTA, "2026-12-15", "Renomear no celular");
        assertEquals(um, dois);
    }

    @Test
    void secaoQueFaltaEhCriada() {
        String r = DocNotaMesclar.mesclar("# x\n", "## Regras\n- Uma regra\n", "2026-12-15", "T");
        assertTrue(r.contains("## Regras\n- Uma regra"));
    }
}
