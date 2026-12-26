package com.geomis.tools;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "tool_event")
public class ToolEvent {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Null = a conversa foi excluída (só os metadados ficam). */
    @Column(name = "conversation_id")
    private String conversationId;

    @Column(name = "tool_key", nullable = false)
    private String toolKey;

    @Column(name = "args_summary")
    private String argsSummary;

    @Column(name = "result_summary")
    private String resultSummary;

    @Column(nullable = false)
    private String status;

    private String provider;
    private String model;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected ToolEvent() {}

    public ToolEvent(String conversationId, String toolKey, String args, String result, String status,
                     String provider, String model) {
        this.conversationId = conversationId;
        this.toolKey = toolKey;
        this.argsSummary = ToolPolicy.summarize(args, 300);
        this.resultSummary = ToolPolicy.summarize(result, 300);
        this.status = status;
        this.provider = provider;
        this.model = model;
    }

    public Long getId() { return id; }
    public String getConversationId() { return conversationId; }
    public String getToolKey() { return toolKey; }
    public String getArgsSummary() { return argsSummary; }
    public String getResultSummary() { return resultSummary; }
    public String getStatus() { return status; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public String getOwner() { return owner; }
}
