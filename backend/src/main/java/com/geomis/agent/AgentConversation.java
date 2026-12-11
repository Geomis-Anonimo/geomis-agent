package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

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

    protected AgentConversation() {}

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

    private void touch() { this.updatedAt = OffsetDateTime.now(); }

    public String getConversationId() { return conversationId; }
    public String getProvider() { return provider; }
    public String getModelAlias() { return modelAlias; }
    public String getModel() { return model; }
    public String getClaudeSessionId() { return claudeSessionId; }
    public OffsetDateTime getContextSince() { return contextSince; }
}
