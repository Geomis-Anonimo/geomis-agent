package com.geomis.whatsapp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WebhookEventsTest {

    static final String G1 = "120363000000000001@g.us";
    static final String G2 = "120363000000000002@g.us";

    @Test
    void groupsUpsertTrazUmaListaDeGrupos() {
        Map<String, Object> body = Map.of("event", "groups.upsert",
                "data", List.of(Map.of("id", G1, "subject", "A"), Map.of("id", G2, "subject", "B")));
        assertEquals(List.of(G1, G2), WebhookEvents.groupJids(body));
    }

    @Test
    void participantesDoGrupoVemNumObjeto() {
        Map<String, Object> body = Map.of("event", "group-participants.update",
                "data", Map.of("id", G1, "action", "add", "participants", List.of("5511999999999@s.whatsapp.net")));
        assertEquals(List.of(G1), WebhookEvents.groupJids(body));
    }

    @Test
    void aceitaONomeDoEventoEmMaiusculas() {
        Map<String, Object> body = Map.of("event", "GROUPS_UPDATE", "data", List.of(Map.of("id", G2)));
        assertEquals(List.of(G2), WebhookEvents.groupJids(body));
    }

    @Test
    void ignoraOutrosEventosEIdsQueNaoSaoGrupo() {
        assertTrue(WebhookEvents.groupJids(Map.of("event", "messages.upsert", "data", Map.of("id", G1))).isEmpty());
        assertTrue(WebhookEvents.groupJids(Map.of("event", "groups.update",
                "data", List.of(Map.of("id", "5511999999999@s.whatsapp.net")))).isEmpty());
        assertTrue(WebhookEvents.groupJids(Map.of("event", "groups.update")).isEmpty());
    }

    @Test
    void estadoDaConexao() {
        assertEquals("open", WebhookEvents.connectionState(Map.of("event", "connection.update", "data", Map.of("state", "open"))));
        assertNull(WebhookEvents.connectionState(Map.of("event", "groups.update", "data", Map.of("state", "open"))));
    }
}
