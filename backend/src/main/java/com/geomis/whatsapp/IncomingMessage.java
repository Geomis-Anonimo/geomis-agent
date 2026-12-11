package com.geomis.whatsapp;

import com.geomis.common.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Mensagem recebida da Evolution (evento messages.upsert), já normalizada. */
public record IncomingMessage(
        String id,
        String chatJid,
        String chatJidAlt,
        boolean fromMe,
        String senderName,
        String text,
        List<String> mentionedJids
) {
    public boolean isGroup() {
        return chatJid != null && chatJid.endsWith("@g.us");
    }

    /** Extrai a mensagem do corpo do webhook. Vazio se não for mensagem de texto. */
    public static Optional<IncomingMessage> fromWebhook(Map<String, Object> body) {
        String event = Json.str(body, "event");
        if (event == null || !event.replace('_', '.').equalsIgnoreCase("messages.upsert")) {
            return Optional.empty();
        }
        Object data = Json.at(body, "data");
        if (data instanceof List<?> l) data = l.isEmpty() ? null : l.get(0);
        if (data == null) return Optional.empty();

        Object msg = Json.at(data, "message");
        String text = firstNonBlank(
                Json.str(msg, "conversation"),
                Json.str(msg, "extendedTextMessage", "text"),
                Json.str(msg, "imageMessage", "caption"),
                Json.str(msg, "videoMessage", "caption"),
                Json.str(msg, "documentMessage", "caption"));
        String id = Json.str(data, "key", "id");
        String chatJid = Json.str(data, "key", "remoteJid");
        if (text == null || id == null || chatJid == null) return Optional.empty();

        List<String> mentions = new ArrayList<>();
        collect(mentions, Json.list(msg, "extendedTextMessage", "contextInfo", "mentionedJid"));
        collect(mentions, Json.list(data, "contextInfo", "mentionedJid"));

        String pushName = Json.str(data, "pushName");
        return Optional.of(new IncomingMessage(
                id,
                chatJid,
                Json.str(data, "key", "remoteJidAlt"),
                Json.bool(data, "key", "fromMe"),
                pushName == null || pushName.isBlank() ? "Desconhecido" : pushName,
                text,
                List.copyOf(mentions)));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static void collect(List<String> out, List<?> values) {
        for (Object v : values) {
            if (v instanceof String s) out.add(s);
        }
    }
}
