package com.geomis.tools;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "mcp_server")
public class McpServer {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String url;

    @Column(name = "auth_type", nullable = false)
    private String authType;

    @Column(name = "auth_header")
    private String authHeader;

    @Column(name = "credential_enc")
    private String credentialEnc;

    @Column(name = "credential_hint")
    private String credentialHint;

    @Column(name = "enabled_web", nullable = false)
    private boolean enabledWeb = true;

    @Column(name = "enabled_whatsapp", nullable = false)
    private boolean enabledWhatsapp;

    @Column(nullable = false)
    private String status = "ok";

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "last_used_at")
    private OffsetDateTime lastUsedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected McpServer() {}

    public McpServer(String slug, String name, String url, String authType, String authHeader) {
        this.slug = slug;
        this.name = name;
        this.url = url;
        this.authType = authType;
        this.authHeader = authHeader;
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getName() { return name; }
    public String getUrl() { return url; }
    public String getAuthType() { return authType; }
    public String getAuthHeader() { return authHeader; }
    public String getCredentialEnc() { return credentialEnc; }
    public String getCredentialHint() { return credentialHint; }
    public boolean isEnabledWeb() { return enabledWeb; }
    public boolean isEnabledWhatsapp() { return enabledWhatsapp; }
    public String getStatus() { return status; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getLastUsedAt() { return lastUsedAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public void setCredential(String enc, String hint) { this.credentialEnc = enc; this.credentialHint = hint; }
    public void setScope(boolean web, boolean whatsapp) { this.enabledWeb = web; this.enabledWhatsapp = whatsapp; }
    public void markOk() { this.status = "ok"; this.lastError = null; }
    public void markError(String error) { this.status = "error"; this.lastError = ToolPolicy.summarize(error, 500); }
    public void touch() { this.lastUsedAt = OffsetDateTime.now(); }

    public boolean enabledFor(String channel) {
        return ToolCatalog.CHANNEL_WHATSAPP.equals(channel) ? enabledWhatsapp : enabledWeb;
    }

    public String getOwner() { return owner; }
}
