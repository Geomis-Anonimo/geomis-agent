package com.geomis.agent;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** Conversas do agente: modelo escolhido e histórico, guardados no Postgres do Geomis. */
@Service
public class ConversationService {

    /** Quantas mensagens anteriores vão como contexto quando não há sessão do Claude para retomar. */
    static final int HISTORY_LIMIT = 30;

    public record HistoryItem(String role, String content) {}

    private final AgentConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final ModelCatalog.Choice defaultChoice;
    private final Optional<ModelCatalog.Choice> fallback;

    public ConversationService(AgentConversationRepository conversations, ConversationMessageRepository messages,
                               GeomisProperties props) {
        this.conversations = conversations;
        this.messages = messages;
        this.defaultChoice = ModelCatalog.resolve(props.agentDefaultModel())
                .orElse(ModelCatalog.resolve("sonnet").orElseThrow());
        this.fallback = ModelCatalog.resolve(props.agentFallbackModel());
    }

    @Transactional
    public AgentConversation getOrCreate(String conversationId) {
        return conversations.findById(conversationId)
                .orElseGet(() -> conversations.save(new AgentConversation(conversationId, defaultChoice)));
    }

    @Transactional
    public AgentConversation setModel(String conversationId, String aliasOrId) {
        ModelCatalog.Choice choice = ModelCatalog.resolve(aliasOrId)
                .orElseThrow(() -> new BusinessException("Modelo desconhecido: \"" + aliasOrId + "\"."));
        AgentConversation c = getOrCreate(conversationId);
        c.apply(choice);
        return conversations.save(c);
    }

    @Transactional
    public void saveClaudeSession(String conversationId, String sessionId) {
        conversations.findById(conversationId).ifPresent(c -> c.setClaudeSessionId(sessionId));
    }

    @Transactional
    public void resetContext(String conversationId) {
        AgentConversation c = getOrCreate(conversationId);
        c.resetContext();
    }

    @Transactional
    public void append(String conversationId, String role, String content, String provider, String model) {
        messages.save(new ConversationMessage(conversationId, role, content, provider, model));
    }

    /** Histórico desde o último /reiniciar-conversa, em ordem cronológica. */
    @Transactional(readOnly = true)
    public List<HistoryItem> history(AgentConversation c) {
        List<ConversationMessage> recent = messages.findByConversationIdAndCreatedAtAfterOrderByCreatedAtDesc(
                c.getConversationId(), c.getContextSince(), PageRequest.of(0, HISTORY_LIMIT));
        List<HistoryItem> out = new ArrayList<>(recent.size());
        for (ConversationMessage m : recent) out.add(new HistoryItem(m.getRole(), m.getContent()));
        Collections.reverse(out);
        return out;
    }

    /** Últimas mensagens (para o chat do painel), em ordem cronológica. */
    @Transactional(readOnly = true)
    public List<ConversationMessage> recent(String conversationId, int limit) {
        List<ConversationMessage> list = new ArrayList<>(messages.findByConversationIdOrderByCreatedAtDesc(
                conversationId, PageRequest.of(0, Math.min(Math.max(limit, 1), 200))));
        Collections.reverse(list);
        return list;
    }

    public Optional<ModelCatalog.Choice> fallback() {
        return fallback;
    }
}
