package com.geomis.auth;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "login_code")
public class LoginCode {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String email;

    @Column(name = "code_hash", nullable = false)
    private String codeHash;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected LoginCode() {}

    public LoginCode(String email, String codeHash, OffsetDateTime expiresAt) {
        this.email = email;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
    }

    public boolean usable(OffsetDateTime now, int maxAttempts) {
        return usedAt == null && attempts < maxAttempts && now.isBefore(expiresAt);
    }

    public void registerFailure() { attempts++; }
    public void markUsed(OffsetDateTime now) { usedAt = now; }

    public String getCodeHash() { return codeHash; }
    public int getAttempts() { return attempts; }
}
