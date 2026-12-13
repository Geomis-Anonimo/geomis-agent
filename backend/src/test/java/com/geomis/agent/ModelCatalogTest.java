package com.geomis.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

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

    @Test
    void idExplicitoDoMesmoModeloDeUmApelidoViraOApelido() {
        assertEquals("opus", ModelCatalog.resolve("claude:claude-opus-5-5").orElseThrow().alias());
    }

    @Test
    void esforcoPorModelo() {
        assertEquals(ModelCatalog.EFFORTS, ModelCatalog.supportedEfforts("claude", "claude-opus-5-5"));
        assertEquals(List.of("baixo", "medio", "alto"), ModelCatalog.supportedEfforts("claude", "claude-opus-4-1"));
        assertTrue(ModelCatalog.supportedEfforts("claude", "claude-haiku-5-5").isEmpty());
        assertTrue(ModelCatalog.supportedEfforts("claude", null).isEmpty());
        assertEquals(List.of("baixo", "medio", "alto"), ModelCatalog.supportedEfforts("openai", "gpt-5"));
        assertEquals(List.of("baixo", "medio", "alto"), ModelCatalog.supportedEfforts("openai", "o3"));
        assertEquals(4, ModelCatalog.supportedEfforts("openai", "gpt-5.2").size());
        assertTrue(ModelCatalog.supportedEfforts("openai", "gpt-4o").isEmpty());
        assertTrue(ModelCatalog.supportedEfforts("openai", "gpt-5-chat-latest").isEmpty());
        assertTrue(ModelCatalog.supportedEfforts("compat", "openai/o3").isEmpty());
    }

    @Test
    void esforcoMaisProximo() {
        var tres = List.of("baixo", "medio", "alto");
        assertEquals("alto", ModelCatalog.nearestEffort("max", tres));
        assertEquals("alto", ModelCatalog.nearestEffort("extra", tres));
        assertEquals("medio", ModelCatalog.nearestEffort("medio", tres));
        assertEquals("medio", ModelCatalog.nearestEffort("baixo", List.of("medio", "alto")));
        assertNull(ModelCatalog.nearestEffort("alto", List.of()));
        assertNull(ModelCatalog.nearestEffort(null, tres));
    }

    @Test
    void normalizaNomeDoEsforco() {
        assertEquals("medio", ModelCatalog.normalizeEffort(" Médio ").orElseThrow());
        assertEquals("max", ModelCatalog.normalizeEffort("MAX").orElseThrow());
        assertTrue(ModelCatalog.normalizeEffort("enorme").isEmpty());
        assertTrue(ModelCatalog.normalizeEffort(null).isEmpty());
    }

    @Test
    void soModelosDeChat() {
        assertTrue(ModelCatalog.isChatModel("openai", "gpt-4o-mini"));
        assertTrue(ModelCatalog.isChatModel("openai", "o3"));
        assertFalse(ModelCatalog.isChatModel("openai", "text-embedding-3-small"));
        assertFalse(ModelCatalog.isChatModel("openai", "whisper-1"));
        assertFalse(ModelCatalog.isChatModel("openai", "gpt-4o-audio-preview"));
        assertFalse(ModelCatalog.isChatModel("openai", "gpt-image-1"));
        assertFalse(ModelCatalog.isChatModel("openai", "gpt-4o-2024-08-06"));
        assertFalse(ModelCatalog.isChatModel("openai", "dall-e-3"));
        assertTrue(ModelCatalog.isChatModel("claude", "claude-opus-5-5"));
        assertFalse(ModelCatalog.isChatModel("claude", "outro-modelo"));
    }

    @Test
    void nomesAmigaveis() {
        assertEquals("Claude Opus 5.5", ModelCatalog.friendlyName("claude", "claude-opus-5-5"));
        assertEquals("Claude Sonnet 4.5", ModelCatalog.friendlyName("claude", "claude-sonnet-4-5-20250929"));
        assertEquals("GPT-4o mini", ModelCatalog.friendlyName("openai", "gpt-4o-mini"));
        assertEquals("o3", ModelCatalog.friendlyName("openai", "o3"));
    }
}
