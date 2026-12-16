package com.geomis.agent;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ChatDiagStoreTest {
    static final class Relogio extends Clock {
        Instant agora = Instant.parse("2026-01-01T10:00:00Z");
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return agora; }
        void avanca(Duration d) { agora = agora.plus(d); }
    }

    private static Map<String, Object> diag() {
        return Map.of(
                "endpoint", "generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                "stream", true, "toolsOffered", 160, "toolsSent", 128, "promptChars", 9000, "outcome", "ok",
                "rounds", List.of(
                        Map.of("status", 200, "events", Map.of("chunk", 3, "ferramenta", 1), "finishReason", "tool_calls",
                                "toolCalls", List.of("azure_devops__criar_work_items_lote"), "textChars", 0),
                        Map.of("status", 200, "events", Map.of("chunk", 2, "texto", 1), "finishReason", "stop",
                                "toolCalls", List.of(), "textChars", 10)));
    }

    @Test
    void desligadoPorPadraoENaoGrava() {
        ChatDiagStore s = new ChatDiagStore(new Relogio());
        s.record("a@x.com", "gemini", "m", diag(), "k");
        assertFalse(s.active("a@x.com"));
        assertTrue(s.list("a@x.com", null).isEmpty());
    }

    @Test
    void ligaPorUmaHoraEDesligaSozinho() {
        Relogio r = new Relogio();
        ChatDiagStore s = new ChatDiagStore(r);
        assertTrue(s.enable("a@x.com").active());
        r.avanca(Duration.ofMinutes(59));
        assertTrue(s.active("a@x.com"));
        r.avanca(Duration.ofMinutes(2));
        assertFalse(s.active("a@x.com"));
        s.record("a@x.com", "gemini", "m", diag(), "k"); // desligado: não grava
        assertEquals(0, s.status("a@x.com").count());
    }

    @Test
    void registraResumoPorMensagemSemSegredos() {
        ChatDiagStore s = new ChatDiagStore(new Relogio());
        s.enable("a@x.com");
        Map<String, Object> d = new java.util.HashMap<>(diag());
        d.put("error", "falhou Bearer abcdef123456 chave-secreta-123456 e <secret_2>");
        s.record("a@x.com", "gemini", "gemini-2.5-pro", d, "chave-secreta-123456");
        ChatDiagStore.Entry e = s.list("a@x.com", null).get(0);
        assertEquals(2, e.rounds());
        assertEquals(200, e.status());
        assertEquals("stop", e.finishReason());
        assertEquals(5, e.events().get("chunk"));
        assertEquals(List.of("azure_devops__criar_work_items_lote"), e.toolCalls());
        assertEquals(160, e.toolsOffered());
        assertEquals(128, e.toolsSent());
        String all = e.toString();
        assertFalse(all.contains("abcdef123456"));
        assertFalse(all.contains("chave-secreta-123456"));
        assertFalse(all.contains("secret_2"));
    }

    @Test
    void registrosSomemEm24hEFiltroPorProvedor() {
        Relogio r = new Relogio();
        ChatDiagStore s = new ChatDiagStore(r);
        s.enable("a@x.com");
        s.record("a@x.com", "gemini", "m", diag(), null);
        s.record("a@x.com", "claude", "m", Map.of(), null);
        assertEquals(1, s.list("a@x.com", "claude").size());
        assertEquals(2, s.list("a@x.com", "").size());
        r.avanca(Duration.ofHours(23));
        assertEquals(2, s.list("a@x.com", null).size());
        r.avanca(Duration.ofHours(2));
        assertTrue(s.list("a@x.com", null).isEmpty());
        s.cleanup();
        assertEquals(0, s.status("a@x.com").count());
    }

    @Test
    void cadaUsuarioVeSoOsProprios_eApagarLimpa() {
        ChatDiagStore s = new ChatDiagStore(new Relogio());
        s.enable("a@x.com");
        s.enable("b@x.com");
        s.record("a@x.com", "gemini", "m", diag(), null);
        assertEquals(1, s.list("a@x.com", null).size());
        assertTrue(s.list("b@x.com", null).isEmpty());
        s.clear("b@x.com");
        assertEquals(1, s.list("a@x.com", null).size());
        s.clear("a@x.com");
        assertTrue(s.list("a@x.com", null).isEmpty());
    }

    @Test
    void limiteDeRegistros() {
        ChatDiagStore s = new ChatDiagStore(new Relogio());
        s.enable("a@x.com");
        for (int i = 0; i < ChatDiagStore.MAX_ENTRIES + 10; i++) s.record("a@x.com", "gemini", "m", Map.of(), null);
        assertEquals(ChatDiagStore.MAX_ENTRIES, s.status("a@x.com").count());
    }
}
