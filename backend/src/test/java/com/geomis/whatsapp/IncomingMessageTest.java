package com.geomis.whatsapp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IncomingMessageTest {

    static Map<String, Object> event(Map<String, Object> message, boolean fromMe) {
        return Map.of(
                "event", "messages.upsert",
                "data", Map.of(
                        "key", Map.of("id", "ABC", "remoteJid", "123@g.us", "fromMe", fromMe),
                        "pushName", "João",
                        "message", message));
    }

    @Test
    void textoSimples() {
        var m = IncomingMessage.fromWebhook(event(Map.of("conversation", "oi"), false)).orElseThrow();
        assertEquals("oi", m.text());
        assertTrue(m.isGroup());
        assertFalse(m.fromMe());
        assertEquals("João", m.senderName());
    }

    @Test
    void textoComMencao() {
        var msg = Map.<String, Object>of("extendedTextMessage", Map.of(
                "text", "@5511999999999 olha isso",
                "contextInfo", Map.of("mentionedJid", List.of("5511999999999@s.whatsapp.net"))));
        var m = IncomingMessage.fromWebhook(event(msg, true)).orElseThrow();
        assertTrue(m.fromMe());
        assertEquals(List.of("5511999999999@s.whatsapp.net"), m.mentionedJids());
    }

    @Test
    void ignoraOutrosEventosEMidiaSemTexto() {
        assertTrue(IncomingMessage.fromWebhook(Map.of("event", "connection.update")).isEmpty());
        assertTrue(IncomingMessage.fromWebhook(event(Map.of("stickerMessage", Map.of()), false)).isEmpty());
    }
}
