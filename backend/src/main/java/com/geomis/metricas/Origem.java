package com.geomis.metricas;

/** De onde veio a chamada de IA (REGRAS.md 22.2): chat do painel, WhatsApp ou evolução do código (documentação do agente). */
public final class Origem {
    private Origem() {}

    public static String de(String conversationId, String channel) {
        if (conversationId != null && conversationId.startsWith("web:evolucao-")) return "evolucoes";
        return "whatsapp".equals(channel) ? "whatsapp" : "chat";
    }
}
