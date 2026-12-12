package com.geomis.monitor;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "monitor_alert")
public class MonitorAlert {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rule_id")
    private MonitorRule rule;

    private String sender;

    private String excerpt;

    @Column(nullable = false)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected MonitorAlert() {}

    public MonitorAlert(MonitorRule rule, String sender, String excerpt, String reason) {
        this.rule = rule;
        this.sender = sender;
        this.excerpt = excerpt;
        this.reason = reason;
    }

    public Long getId() { return id; }
    public MonitorRule getRule() { return rule; }
    public String getSender() { return sender; }
    public String getExcerpt() { return excerpt; }
    public String getReason() { return reason; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public String getOwner() { return owner; }
}
