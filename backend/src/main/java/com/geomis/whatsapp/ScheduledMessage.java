package com.geomis.whatsapp;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Mensagem que o agente agendou para uma conversa liberada. */
@Entity
@Table(name = "agent_scheduled_message")
public class ScheduledMessage {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    public static final String PENDING = "pending", SENT = "sent", FAILED = "failed", CANCELED = "canceled";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chat_jid", nullable = false)
    private String chatJid;

    @Column(name = "chat_name", nullable = false)
    private String chatName;

    @Column(nullable = false)
    private String text;

    @Column(name = "send_at", nullable = false)
    private OffsetDateTime sendAt;

    @Column(nullable = false)
    private String status = PENDING;

    private String error;

    @Column(name = "conversation_id")
    private String conversationId;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "sent_at")
    private OffsetDateTime sentAt;

    protected ScheduledMessage() {}

    public ScheduledMessage(WriteTarget target, String text, OffsetDateTime sendAt, String conversationId) {
        this.chatJid = target.getChatJid();
        this.chatName = target.getChatName();
        this.text = text;
        this.sendAt = sendAt;
        this.conversationId = conversationId;
    }

    public void sent() { status = SENT; sentAt = OffsetDateTime.now(); error = null; }
    public void failed(String why) { status = FAILED; error = why.length() > 300 ? why.substring(0, 300) : why; }
    public void cancel() { status = CANCELED; }
    public boolean isPending() { return PENDING.equals(status); }

    public Long getId() { return id; }
    public String getChatJid() { return chatJid; }
    public String getChatName() { return chatName; }
    public String getText() { return text; }
    public OffsetDateTime getSendAt() { return sendAt; }
    public String getStatus() { return status; }
    public String getError() { return error; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getSentAt() { return sentAt; }

    public String getOwner() { return owner; }
}
