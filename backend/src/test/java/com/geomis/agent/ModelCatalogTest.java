package com.geomis.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogTest {

    @Test
    void resolveApelidos() {
        var sonnet = ModelCatalog.resolve("Sonnet").orElseThrow();
        assertEquals("claude", sonnet.provider());
        assertEquals("claude-sonnet-5-5", sonnet.model());

        var gpt = ModelCatalog.resolve("gpt").orElseThrow();
        assertEquals("openai", gpt.provider());
        assertNull(gpt.model()); // usa OPENAI_MODEL do .env
    }

    @Test
    void aceitaIdExplicitoComProvedor() {
        var c = ModelCatalog.resolve("openai:gpt-test-1").orElseThrow();
        assertEquals("openai", c.provider());
        assertEquals("gpt-test-1", c.model());
    }

    @Test
    void recusaDesconhecidoOuMalFormado() {
        assertTrue(ModelCatalog.resolve("gemini").isEmpty());
        assertTrue(ModelCatalog.resolve("xai:grok").isEmpty());
        assertTrue(ModelCatalog.resolve("openai:../../etc").isEmpty());
        assertTrue(ModelCatalog.resolve("").isEmpty());
        assertTrue(ModelCatalog.resolve(null).isEmpty());
    }
}
