package com.geomis.whatsapp;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Conversa (grupo ou contato) em que o dono liberou escrita do agente. */
@Entity
@Table(name = "agent_write_target")
public class WriteTarget {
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
}
