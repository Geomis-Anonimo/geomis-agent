package com.geomis.tools;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "mcp_server")
public class McpServer {
    public static final String STATUS_NEEDS_AUTH = "needs_auth";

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

    /** Nomes dos cabeçalhos (auth_type = headers), separados por vírgula. Os valores ficam cifrados em credential_enc. */
    @Column(name = "header_names")
    private String headerNames;

    @Column(name = "oauth_client_id_enc")
    private String oauthClientIdEnc;

    @Column(name = "oauth_client_secret_enc")
    private String oauthClientSecretEnc;

    @Column(name = "oauth_scopes")
    private String oauthScopes;

    @Column(name = "oauth_authorize_url")
    private String oauthAuthorizeUrl;

    @Column(name = "oauth_token_url")
    private String oauthTokenUrl;

    /** Só leitura aqui: quem grava os tokens é o McpOAuth (JDBC), para duas renovações não se sobrescreverem. */
    @Column(name = "oauth_tokens_enc", insertable = false, updatable = false)
    private String oauthTokensEnc;

    /** Azure DevOps: projeto padrão (opcional) quando a ferramenta não recebe "projeto". */
    @Column(name = "default_project")
    private String defaultProject;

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
    public String getHeaderNames() { return headerNames; }
    public String getOauthClientIdEnc() { return oauthClientIdEnc; }
    public String getOauthClientSecretEnc() { return oauthClientSecretEnc; }
    public String getOauthScopes() { return oauthScopes; }
    public String getOauthAuthorizeUrl() { return oauthAuthorizeUrl; }
    public String getOauthTokenUrl() { return oauthTokenUrl; }
    public String getDefaultProject() { return defaultProject; }
    public boolean isOauthConnected() { return oauthTokensEnc != null; }
    public boolean isEnabledWeb() { return enabledWeb; }
    public boolean isEnabledWhatsapp() { return enabledWhatsapp; }
    public String getStatus() { return status; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getLastUsedAt() { return lastUsedAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }

    public void setCredential(String enc, String hint) { this.credentialEnc = enc; this.credentialHint = hint; }
    public void setDefaultProject(String project) { this.defaultProject = project; }
    public void setHeaderNames(String names) { this.headerNames = names; }
    public void setOauth(String clientIdEnc, String clientSecretEnc, String scopes, String authorizeUrl, String tokenUrl) {
        this.oauthClientIdEnc = clientIdEnc;
        this.oauthClientSecretEnc = clientSecretEnc;
        this.oauthScopes = scopes;
        this.oauthAuthorizeUrl = authorizeUrl;
        this.oauthTokenUrl = tokenUrl;
    }
    public void setScope(boolean web, boolean whatsapp) { this.enabledWeb = web; this.enabledWhatsapp = whatsapp; }
    public void markOk() { this.status = "ok"; this.lastError = null; }
    /** OAuth ainda não autorizado, ou refresh recusado: o dono precisa clicar em Autorizar/Reconectar. */
    public void markNeedsAuth(String reason) { this.status = STATUS_NEEDS_AUTH; this.lastError = ToolPolicy.summarize(reason, 500); }
    public void markError(String error) { this.status = "error"; this.lastError = ToolPolicy.summarize(error, 500); }
    public void touch() { this.lastUsedAt = OffsetDateTime.now(); }

    public boolean enabledFor(String channel) {
        return ToolCatalog.CHANNEL_WHATSAPP.equals(channel) ? enabledWhatsapp : enabledWeb;
    }

    public String getOwner() { return owner; }
}
