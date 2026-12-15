package com.geomis.whatsapp;

import com.geomis.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Único ponto de envio do agente: prefixa [GEOMIS], registra o ID (anti-loop) e só envia
 * onde a {@link SendPolicy} permite (grupo do agente só seu, ou conversa com escrita liberada).
 */
@Component
public class AgentMessenger {
    private static final Logger log = LoggerFactory.getLogger(AgentMessenger.class);
    public static final String PREFIX = "[GEOMIS]";
    /** Prefixo antigo: mensagens já enviadas com ele continuam sendo reconhecidas como do agente. */
    public static final String LEGACY_PREFIX = "[AGENTE]";

    public static boolean hasAgentPrefix(String text) {
        return text != null && (text.startsWith(PREFIX) || text.startsWith(LEGACY_PREFIX));
    }

    private final EvolutionClient evolution;
    private final AgentSentMessageRepository sent;
    private final SettingsService settings;
    private final SendPolicy policy;

    public AgentMessenger(EvolutionClient evolution, AgentSentMessageRepository sent, SettingsService settings,
                          SendPolicy policy) {
        this.evolution = evolution;
        this.sent = sent;
        this.settings = settings;
        this.policy = policy;
    }

    /** Envia para o grupo do agente. Se ainda não houver grupo definido, só registra no log. */
    public void toAgentGroup(String text) {
        settings.agentGroupJid().ifPresentOrElse(
                jid -> send(jid, text),
                () -> log.warn("Grupo do agente não definido. Mensagem descartada ({} caracteres).", text.length()));
    }

    /** Envia para um chat. Devolve false se a conversa não permite escrita do agente ou se o envio falhou. */
    public boolean send(String jid, String text) {
        if (!policy.canSend(jid)) {
            log.warn("Envio bloqueado: o agente não tem permissão de escrita nessa conversa ({} caracteres).", text.length());
            return false;
        }
        String body = hasAgentPrefix(text) ? text : PREFIX + " " + text;
        try {
            String id = evolution.sendText(jid, body);
            if (id != null) sent.save(new AgentSentMessage(id));
            return true;
        } catch (Exception e) {
            log.error("Falha ao enviar mensagem do agente: {}", e.getMessage());
            return false;
        }
    }

    public boolean wasSentByAgent(String messageId) {
        return messageId != null && sent.existsById(messageId);
    }
}
