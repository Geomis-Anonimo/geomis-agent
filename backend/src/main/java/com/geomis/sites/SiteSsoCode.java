package com.geomis.sites;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "site_sso_code")
public class SiteSsoCode {
    @Id @Column(name = "code_hash") private String codeHash;
    @Column(name = "site_id", nullable = false) private Long siteId;
    @Column(name = "expires_at", nullable = false) private OffsetDateTime expiresAt;

    protected SiteSsoCode() {}

    public SiteSsoCode(String codeHash, Long siteId, OffsetDateTime expiresAt) {
        this.codeHash = codeHash;
        this.siteId = siteId;
        this.expiresAt = expiresAt;
    }

    public Long getSiteId() { return siteId; }
    public OffsetDateTime getExpiresAt() { return expiresAt; }
}
