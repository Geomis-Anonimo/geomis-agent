package com.geomis.whatsapp;

import com.geomis.common.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Eventos da Evolution que não são mensagem: mudanças de grupo e de conexão.
 * Depende só do mínimo do formato: o JID do grupo em "id" e o estado em "state".
 */
public final class WebhookEvents {

    private WebhookEvents() {}

    /** "groups.upsert" → "GROUPS_UPSERT" (mesma normalização da Evolution). */
    static String normalize(String event) {
        return event == null ? "" : event.replaceAll("[.\\-]", "_").toUpperCase(Locale.ROOT);
    }

    /** JIDs de grupo citados num evento de grupo (groups.upsert, groups.update, group-participants.update). Vazio se não for. */
    public static List<String> groupJids(Map<String, Object> body) {
        String event = normalize(Json.str(body, "event"));
        if (!event.equals("GROUPS_UPSERT") && !event.equals("GROUPS_UPDATE") && !event.equals("GROUP_PARTICIPANTS_UPDATE")) {
            return List.of();
        }
        Object data = Json.at(body, "data");
        List<String> out = new ArrayList<>();
        if (data instanceof List<?> items) {
            for (Object item : items) addGroupJid(out, Json.str(item, "id"));
        } else {
            addGroupJid(out, Json.str(data, "id"));
        }
        return out;
    }

    /** Estado em connection.update ("open", "close", "connecting"…). Null se não for esse evento. */
    public static String connectionState(Map<String, Object> body) {
        if (!normalize(Json.str(body, "event")).equals("CONNECTION_UPDATE")) return null;
        return Json.str(body, "data", "state");
    }

    private static void addGroupJid(List<String> out, String jid) {
        if (jid != null && jid.endsWith("@g.us") && out.size() < 200) out.add(jid);
    }
}
