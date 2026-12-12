package com.geomis.notify;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;


@Entity
@Table(name = "notification_rule")
public class NotificationRule {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false) private String event;
    @Column(nullable = false, updatable = false) private String channel;
    @Column(nullable = false) private boolean enabled;

    protected NotificationRule() {}

    public NotificationRule(String event, String channel, boolean enabled) {
        this.event = event;
        this.channel = channel;
        this.enabled = enabled;
    }

    public String getEvent() { return event; }
    public String getChannel() { return channel; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getOwner() { return owner; }
}
