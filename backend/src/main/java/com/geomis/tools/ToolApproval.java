package com.geomis.tools;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "tool_approval")
public class ToolApproval {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    public static final String PENDING = "pending";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Null = a conversa foi excluída (só os metadados ficam). */
    @Column(name = "conversation_id")
    private String conversationId;

    @Column(name = "tool_key", nullable = false)
    private String toolKey;

    @Column(name = "args_json", nullable = false)
    private String argsJson;

    @Column(nullable = false)
    private String status = PENDING;

    @Column(name = "result_summary")
    private String resultSummary;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "decided_at")
    private OffsetDateTime decidedAt;

    protected ToolApproval() {}

    public ToolApproval(String conversationId, String toolKey, String argsJson, OffsetDateTime expiresAt) {
        this.conversationId = conversationId;
        this.toolKey = toolKey;
        this.argsJson = argsJson;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public String getConversationId() { return conversationId; }
    public String getToolKey() { return toolKey; }
    public String getArgsJson() { return argsJson; }
    public String getStatus() { return status; }
    public String getResultSummary() { return resultSummary; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getExpiresAt() { return expiresAt; }
    public OffsetDateTime getDecidedAt() { return decidedAt; }

    public boolean isPending() { return PENDING.equals(status); }

    public void decide(String status, String result) {
        this.status = status;
        this.resultSummary = ToolPolicy.summarize(result, 1000);
        this.decidedAt = OffsetDateTime.now();
    }

    public String getOwner() { return owner; }
}
