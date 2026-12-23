package com.geomis.notify;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Aviso que saiu por push, guardado para o sininho do painel (REGRAS.md 16). */
@Entity
@Table(name = "notificacao")
public class Notificacao {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String event;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String body;

    @Column(nullable = false)
    private String url;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "read_at")
    private OffsetDateTime readAt;

    protected Notificacao() {}

    public Notificacao(String event, String title, String body, String url) {
        this.event = event;
        this.title = title;
        this.body = body;
        this.url = url;
    }

    public void marcarLida() {
        if (readAt == null) readAt = OffsetDateTime.now();
    }

    public Long getId() { return id; }
    public String getEvent() { return event; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getUrl() { return url; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getReadAt() { return readAt; }
}
