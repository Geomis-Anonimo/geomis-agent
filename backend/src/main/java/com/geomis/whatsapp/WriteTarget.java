package com.geomis.whatsapp;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Conversa (grupo ou contato) em que o dono liberou escrita do agente. */
@Entity
@Table(name = "agent_write_target")
public class WriteTarget {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chat_jid", nullable = false, unique = true)
    private String chatJid;

    @Column(name = "chat_name", nullable = false)
    private String chatName;

    @Column(name = "is_group", nullable = false)
    private boolean group;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected WriteTarget() {}

    public WriteTarget(String chatJid, String chatName, boolean group) {
        this.chatJid = chatJid;
        this.chatName = chatName;
        this.group = group;
    }

    public Long getId() { return id; }
    public String getChatJid() { return chatJid; }
    public String getChatName() { return chatName; }
    public boolean isGroup() { return group; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public String getOwner() { return owner; }
}
