package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "agent_conversation")
public class AgentConversation {
    @Id
    @Column(name = "conversation_id")
    private String conversationId;

    @Column(nullable = false)
    private String provider;

    @Column(name = "model_alias", nullable = false)
    private String modelAlias;

    private String model;

    @Column(name = "claude_session_id")
    private String claudeSessionId;

    @Column(name = "context_since", nullable = false)
    private OffsetDateTime contextSince = OffsetDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    /** E-mail do dono. Só nas conversas do painel ("web:<uuid>"); null no WhatsApp. */
    private String owner;

    private String title;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    /** Última mensagem. Null enquanto a conversa está vazia (não aparece nos Recentes). */
    @Column(name = "last_message_at")
    private OffsetDateTime lastMessageAt;

    protected AgentConversation() {}

    /** Conversa nova do painel. */
    public static AgentConversation web(String owner, ModelCatalog.Choice choice) {
        AgentConversation c = new AgentConversation("web:" + UUID.randomUUID(), choice);
        c.owner = owner;
        return c;
    }

    public AgentConversation(String conversationId, ModelCatalog.Choice choice) {
        this.conversationId = conversationId;
        apply(choice);
    }

    /** Troca de modelo. Mudou de provedor: a sessão do Claude não serve mais (o histórico vem do Postgres). */
    public void apply(ModelCatalog.Choice choice) {
        if (provider != null && !provider.equals(choice.provider())) claudeSessionId = null;
        // Mesmo dentro do Claude, um modelo diferente pode retomar a sessão: mantemos o id
        this.provider = choice.provider();
        this.modelAlias = choice.alias();
        this.model = choice.model();
        touch();
    }

    public void setClaudeSessionId(String id) {
        this.claudeSessionId = id;
        touch();
    }

    public void resetContext() {
        this.claudeSessionId = null;
        this.contextSince = OffsetDateTime.now();
        touch();
    }

    /** Registra uma mensagem: a 1ª do dono vira o título. */
    public void messageAdded(String role, String content) {
        this.lastMessageAt = OffsetDateTime.now();
        if (title == null && "user".equals(role) && content != null) {
            String t = content.replaceAll("\\s+", " ").strip();
            this.title = t.length() > 80 ? t.substring(0, 79) + "…" : t;
        }
    }

    private void touch() { this.updatedAt = OffsetDateTime.now(); }

    public String getConversationId() { return conversationId; }
    public String getProvider() { return provider; }
    public String getModelAlias() { return modelAlias; }
    public String getModel() { return model; }
    public String getClaudeSessionId() { return claudeSessionId; }
    public OffsetDateTime getContextSince() { return contextSince; }
    public String getOwner() { return owner; }
    public String getTitle() { return title; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getLastMessageAt() { return lastMessageAt; }

    /** Id que o painel usa: o uuid, sem o prefixo "web:". */
    public String publicId() {
        return conversationId.startsWith("web:") ? conversationId.substring(4) : conversationId;
    }
}
