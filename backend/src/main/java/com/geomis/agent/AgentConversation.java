package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "agent_conversation")
public class AgentConversation {
    public static final String PRIVADO = "PRIVADO";
    public static final String COMPARTILHADO = "COMPARTILHADO";
    public static final String PUBLICO = "PUBLICO";
    static final String WEB_PREFIX = "web:";

    @Id
    @Column(name = "conversation_id")
    private String conversationId;

    /** Id público (uuid) que o painel usa. Nas conversas "web:<uuid>" é o próprio uuid; no WhatsApp é um uuid à parte. */
    @Column(name = "public_id", nullable = false, updatable = false)
    private UUID publicId;

    @Column(nullable = false)
    private String provider;

    @Column(name = "model_alias", nullable = false)
    private String modelAlias;

    private String model;

    /** baixo|medio|alto|extra|max; null = padrão do modelo. Sempre um nível que o modelo aceita (ModelCatalog). */
    private String effort;

    @Column(name = "claude_session_id")
    private String claudeSessionId;

    @Column(name = "context_since", nullable = false)
    private OffsetDateTime contextSince = OffsetDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    /** E-mail do dono (quem criou; no WhatsApp, o dono da instância). */
    private String owner;

    /** PRIVADO, COMPARTILHADO ou PUBLICO (REGRAS.md 19.4). */
    @Column(nullable = false)
    private String visibilidade = PRIVADO;

    private String title;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    /** Última mensagem. Null enquanto a conversa está vazia (não aparece nos Recentes). */
    @Column(name = "last_message_at")
    private OffsetDateTime lastMessageAt;

    /** Quando foi arquivada (soft delete, REGRAS.md 11.1). Null = ativa. */
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;

    protected AgentConversation() {}

    /** Conversa nova do painel. */
    public static AgentConversation web(String owner, ModelCatalog.Choice choice) {
        return new AgentConversation(WEB_PREFIX + UUID.randomUUID(), choice, owner);
    }

    public AgentConversation(String conversationId, ModelCatalog.Choice choice, String owner) {
        this.conversationId = conversationId;
        this.publicId = conversationId.startsWith(WEB_PREFIX) ? UUID.fromString(conversationId.substring(WEB_PREFIX.length())) : UUID.randomUUID();
        this.owner = owner;
        apply(choice);
    }

    /** Conversa nova do painel, com o modelo e o esforço padrão do dono. */
    public static AgentConversation web(String owner, ModelCatalog.Choice choice, String effort) {
        AgentConversation c = web(owner, choice);
        c.setEffort(effort);
        return c;
    }

    /**
     * Troca de modelo. Mudou de provedor: a sessão do Claude não serve mais (o histórico vem do Postgres).
     * O esforço acompanha: se o novo modelo não o aceita, cai para o nível aceito mais próximo (ou nenhum).
     */
    public void apply(ModelCatalog.Choice choice) {
        if (provider != null && !provider.equals(choice.provider())) claudeSessionId = null;
        // Mesmo dentro do Claude, um modelo diferente pode retomar a sessão: mantemos o id
        this.provider = choice.provider();
        this.modelAlias = choice.alias();
        this.model = choice.model();
        this.effort = ModelCatalog.nearestEffort(effort, ModelCatalog.supportedEfforts(choice.provider(), choice.model()));
        touch();
    }

    /** Esforço (já validado contra o modelo da conversa). Null = padrão do modelo. */
    public void setEffort(String effort) {
        this.effort = effort;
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

    /** Registra uma mensagem: a 1ª do usuário vira o título. */
    public void messageAdded(String role, String content) {
        this.lastMessageAt = OffsetDateTime.now();
        // nova fala do usuário (ex.: no WhatsApp) traz a conversa arquivada de volta aos Recentes
        if ("user".equals(role)) archivedAt = null;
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
    public String getEffort() { return effort; }

    /** Níveis de esforço que o modelo desta conversa aceita. */
    public java.util.List<String> supportedEfforts() { return ModelCatalog.supportedEfforts(provider, model); }
    public String getClaudeSessionId() { return claudeSessionId; }
    public OffsetDateTime getContextSince() { return contextSince; }
    public String getOwner() { return owner; }
    public String getVisibilidade() { return visibilidade; }

    /** Tem (ou pode ter) mais de uma pessoa escrevendo: o agente recebe o nome de quem fala. */
    public boolean isShared() { return !PRIVADO.equals(visibilidade); }

    public void setVisibilidade(String v) {
        this.visibilidade = v;
        touch();
    }

    public boolean isArchived() { return archivedAt != null; }
    public OffsetDateTime getArchivedAt() { return archivedAt; }

    /** Arquivar de novo mantém a data do primeiro arquivamento. */
    public void archive() {
        if (archivedAt == null) archivedAt = OffsetDateTime.now();
    }

    public void restore() { archivedAt = null; }

    public String getTitle() { return title; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getLastMessageAt() { return lastMessageAt; }

    /** Conversa criada no painel (id "web:<uuid>"). As outras são do WhatsApp (id = JID do chat). */
    public boolean isWeb() { return conversationId.startsWith(WEB_PREFIX); }

    /** Id que o painel usa (uuid). */
    public String publicId() {
        return publicId.toString();
    }
}
