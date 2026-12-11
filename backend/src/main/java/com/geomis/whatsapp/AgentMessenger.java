package com.geomis.whatsapp;

import com.geomis.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Único ponto de envio do agente: prefixa [AGENTE] e registra o ID (anti-loop). */
@Component
public class AgentMessenger {
    private static final Logger log = LoggerFactory.getLogger(AgentMessenger.class);
    public static final String PREFIX = "[AGENTE]";

    private final EvolutionClient evolution;
    private final AgentSentMessageRepository sent;
    private final SettingsService settings;

    public AgentMessenger(EvolutionClient evolution, AgentSentMessageRepository sent, SettingsService settings) {
        this.evolution = evolution;
        this.sent = sent;
        this.settings = settings;
    }

    /** Envia para o grupo do agente. Se ainda não houver grupo definido, só registra no log. */
    public void toAgentGroup(String text) {
        settings.agentGroupJid().ifPresentOrElse(
                jid -> send(jid, text),
                () -> log.warn("Grupo do agente não definido. Mensagem descartada ({} caracteres).", text.length()));
    }

    /** Envia para um chat específico. Use só para o grupo do agente (regra anti-banimento). */
    public void send(String jid, String text) {
        String body = text.startsWith(PREFIX) ? text : PREFIX + " " + text;
        try {
            String id = evolution.sendText(jid, body);
            if (id != null) sent.save(new AgentSentMessage(id));
        } catch (Exception e) {
            log.error("Falha ao enviar mensagem do agente: {}", e.getMessage());
        }
    }

    public boolean wasSentByAgent(String messageId) {
        return messageId != null && sent.existsById(messageId);
    }
}
