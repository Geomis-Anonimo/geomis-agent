package com.geomis.auth;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "auth_session")
public class AuthSession {
    @Id
    private String jti;

    @Column(nullable = false)
    private String email;

    @Column(name = "user_agent")
    private String userAgent;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    protected AuthSession() {}

    public AuthSession(String jti, String email, String userAgent, OffsetDateTime expiresAt) {
        this.jti = jti;
        this.email = email;
        this.userAgent = userAgent;
        this.expiresAt = expiresAt;
    }

    public boolean active(OffsetDateTime now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    public void revoke(OffsetDateTime now) {
        if (revokedAt == null) revokedAt = now;
    }

    public String getJti() { return jti; }
    public String getEmail() { return email; }
    public String getUserAgent() { return userAgent; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getExpiresAt() { return expiresAt; }
}
