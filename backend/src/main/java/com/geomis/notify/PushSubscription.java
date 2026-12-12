package com.geomis.notify;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "push_subscription")
public class PushSubscription {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String endpoint;

    @Column(nullable = false)
    private String p256dh;

    @Column(nullable = false)
    private String auth;

    private String label;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected PushSubscription() {}

    public PushSubscription(String endpoint, String p256dh, String auth, String label) {
        this.endpoint = endpoint;
        this.p256dh = p256dh;
        this.auth = auth;
        this.label = label;
    }

    public Long getId() { return id; }
    public String getEndpoint() { return endpoint; }
    public String getP256dh() { return p256dh; }
    public String getAuth() { return auth; }
    public String getLabel() { return label; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public String getOwner() { return owner; }
}
