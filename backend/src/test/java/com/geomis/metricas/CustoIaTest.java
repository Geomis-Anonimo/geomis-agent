package com.geomis.metricas;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CustoIaTest {
    private final List<CustoIa.Preco> precos = List.of(
            new CustoIa.Preco("gpt-4o", 2.5, 10),
            new CustoIa.Preco("gpt-4o-mini", 0.15, 0.6));

    @Test
    void estimaPeloPrecoPorMilhao() {
        CustoIa.Resultado r = CustoIa.calcular(precos, "gpt-4o", 2_000_000, 500_000, null, false);
        assertEquals("estimado", r.tipo());
        assertEquals(2 * 2.5 + 0.5 * 10, r.usd(), 1e-9);
    }

    @Test
    void usaOPrefixoMaisLongoEIgnoraOProvedorDoOpenRouter() {
        assertEquals(0.15, CustoIa.achar(precos, "gpt-4o-mini-2024").orElseThrow().entradaMi());
        assertEquals(0.15, CustoIa.achar(precos, "openai/GPT-4o-mini").orElseThrow().entradaMi());
        assertTrue(CustoIa.achar(precos, "modelo-desconhecido").isEmpty());
    }

    @Test
    void custoRealDoProvedorVenceAEstimativa() {
        CustoIa.Resultado r = CustoIa.calcular(precos, "gpt-4o", 1_000_000, 0, 0.0123, false);
        assertEquals("real", r.tipo());
        assertEquals(0.0123, r.usd());
    }

    @Test
    void assinaturaFicaMarcadaComoEquivalente() {
        assertEquals("eq", CustoIa.calcular(precos, "gpt-4o", 1000, 1000, null, true).tipo());
        assertEquals("eq", CustoIa.calcular(List.of(), "claude-x", 1000, 1000, 0.5, true).tipo());
    }

    @Test
    void semPrecoNemCustoRealNaoInventaValor() {
        CustoIa.Resultado r = CustoIa.calcular(precos, "outro", 1000, 1000, null, false);
        assertEquals("sem_preco", r.tipo());
        assertNull(r.usd());
    }
}
