package com.geomis.monitor;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.List;

@Entity
@Table(name = "monitor_rule")
public class MonitorRule {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chat_jid", nullable = false)
    private String chatJid;

    @Column(name = "chat_name", nullable = false)
    private String chatName;

    @Column(name = "is_group", nullable = false)
    private boolean group;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "keywords", columnDefinition = "text[]", nullable = false)
    private String[] keywords = new String[0];

    @Column(name = "notify_mention", nullable = false)
    private boolean notifyMention;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "removed_at")
    private OffsetDateTime removedAt;

    protected MonitorRule() {}

    public MonitorRule(String chatJid, String chatName, boolean group, List<String> keywords, boolean notifyMention) {
        this.chatJid = chatJid;
        this.chatName = chatName;
        this.group = group;
        this.keywords = keywords.toArray(String[]::new);
        this.notifyMention = notifyMention;
    }

    public void deactivate() {
        this.active = false;
        this.removedAt = OffsetDateTime.now();
    }

    public Long getId() { return id; }
    public String getChatJid() { return chatJid; }
    public String getChatName() { return chatName; }
    public boolean isGroup() { return group; }
    public List<String> getKeywords() { return List.of(keywords); }
    public boolean isNotifyMention() { return notifyMention; }
    public boolean isActive() { return active; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public String getOwner() { return owner; }
}
