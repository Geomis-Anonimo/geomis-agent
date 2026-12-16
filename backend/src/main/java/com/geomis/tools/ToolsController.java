package com.geomis.tools;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Painel: MCPs, ferramentas, registro e aprovações. A credencial nunca sai daqui, só a dica ••••xxxx. */
@RestController
@RequestMapping("/api")
public class ToolsController {

    public record CreateServerRequest(@NotBlank @Size(max = 80) String name,
                                      @NotBlank @Size(max = 500) String url,
                                      @NotBlank String authType,
                                      @Size(max = 60) String authHeader,
                                      @Size(max = 4000) String credential,
                                      @NotNull Boolean enabledWeb,
                                      @NotNull Boolean enabledWhatsapp,
                                      @Size(max = McpServerService.MAX_HEADERS) List<@Valid HeaderRequest> headers,
                                      @Valid OAuthRequest oauth,
                                      @Size(max = 200) String defaultProject) {}

    public record AzureTestDto(List<String> projects) {}

    public record HeaderRequest(@Size(max = 60) String name, @Size(max = 4000) String value) {}

    public record OAuthRequest(@Size(max = 500) String clientId, @Size(max = 500) String clientSecret,
                               @Size(max = 1000) String scopes, @Size(max = 500) String authorizeUrl,
                               @Size(max = 500) String tokenUrl) {}

    public record OAuthStartRequest(@NotBlank @Size(max = 300) String redirectUri) {}

    public record OAuthStartDto(String authorizeUrl) {}

    public record ScopeRequest(@NotNull Boolean enabledWeb, @NotNull Boolean enabledWhatsapp) {}

    public record CredentialRequest(@NotBlank @Size(max = 4000) String credential) {}

    public record PermissionRequest(@NotBlank String permission) {}

    public record ServerDto(Long id, String slug, String name, String url, String authType, String authHeader,
                            String credentialHint, List<String> headerNames, String oauthScopes,
                            String oauthAuthorizeUrl, String oauthTokenUrl, boolean oauthConnected, boolean enabledWeb, boolean enabledWhatsapp,
                            String status, String lastError, OffsetDateTime lastUsedAt, long toolCount,
                            boolean traceActive, int traceCount, String defaultProject) {}

    public record TraceStatusDto(boolean active, int count, OffsetDateTime expiresAt) {}

    public record ToolDto(String key, Long serverId, String description, String permission, boolean destructive,
                          Map<String, Object> inputSchema) {}

    public record EventDto(Long id, String conversationId, String toolKey, String args, String result,
                           String status, String provider, String model, OffsetDateTime createdAt) {}

    public record ApprovalDto(Long id, String conversationId, String toolKey, String args, String status,
                              String result, OffsetDateTime createdAt, OffsetDateTime expiresAt, String summary) {}

    public record DecisionDto(String message) {}

    private final McpServerService servers;
    private final ToolCatalog catalog;
    private final ApprovalService approvals;

    public ToolsController(McpServerService servers, ToolCatalog catalog, ApprovalService approvals) {
        this.servers = servers;
        this.catalog = catalog;
        this.approvals = approvals;
    }

    // ---- MCPs ----

    @GetMapping("/mcp/servers")
    public List<ServerDto> servers() {
        List<ToolPermission> tools = catalog.all();
        return servers.list().stream().map(s -> dto(s, tools, servers.traceStatus(s.getId()))).toList();
    }

    @PostMapping("/mcp/servers")
    @ResponseStatus(HttpStatus.CREATED)
    public ServerDto create(@Valid @RequestBody CreateServerRequest r) {
        McpServer s = servers.create(new McpServerService.CreateInput(r.name(), r.url(), r.authType(), r.authHeader(),
                r.credential(), r.enabledWeb(), r.enabledWhatsapp(),
                r.headers() == null ? null : r.headers().stream().map(h -> new McpServerService.Header(h.name(), h.value())).toList(),
                r.oauth() == null ? null : new McpServerService.OAuthInput(r.oauth().clientId(), r.oauth().clientSecret(),
                        r.oauth().scopes(), r.oauth().authorizeUrl(), r.oauth().tokenUrl()),
                r.defaultProject()));
        return dto(s, catalog.all());
    }

    @PostMapping("/mcp/servers/{id}/refresh")
    public ServerDto refresh(@PathVariable long id) {
        return dto(servers.refresh(id), catalog.all());
    }

    /** Azure DevOps: "Testar conexão" lista os projetos que o PAT acessa. */
    @PostMapping("/mcp/servers/{id}/test")
    public AzureTestDto test(@PathVariable long id) {
        return new AzureTestDto(servers.testAzure(id));
    }

    /** Autorizar/Reconectar: devolve a URL da tela de consentimento; o painel leva o navegador até ela. */
    @PostMapping("/mcp/servers/{id}/oauth/start")
    public OAuthStartDto oauthStart(@PathVariable long id, @Valid @RequestBody OAuthStartRequest r) {
        return new OAuthStartDto(servers.oauthStart(id, r.redirectUri()));
    }

    // ---- diagnóstico temporário (desligado por padrão; some sozinho) ----

    @PostMapping("/mcp/servers/{id}/trace")
    public TraceStatusDto traceEnable(@PathVariable long id) {
        McpTraceStore.Status st = servers.traceEnable(id);
        return new TraceStatusDto(st.active(), st.count(), st.expiresAt());
    }

    @GetMapping("/mcp/servers/{id}/trace")
    public List<McpTraceStore.Entry> trace(@PathVariable long id) {
        return servers.traceList(id);
    }

    @DeleteMapping("/mcp/servers/{id}/trace")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void traceClear(@PathVariable long id) {
        servers.traceClear(id);
    }

    @PutMapping("/mcp/servers/{id}/scope")
    public ServerDto scope(@PathVariable long id, @Valid @RequestBody ScopeRequest r) {
        return dto(servers.setScope(id, r.enabledWeb(), r.enabledWhatsapp()), catalog.all());
    }

    @PutMapping("/mcp/servers/{id}/credential")
    public ServerDto credential(@PathVariable long id, @Valid @RequestBody CredentialRequest r) {
        return dto(servers.replaceCredential(id, r.credential()), catalog.all());
    }

    @DeleteMapping("/mcp/servers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        servers.delete(id);
    }

    // ---- ferramentas (skills internas + MCP) ----

    @GetMapping("/tools")
    public List<ToolDto> tools() {
        return catalog.all().stream().map(p -> new ToolDto(p.getToolKey(),
                p.getServer() == null ? null : p.getServer().getId(), p.getDescription(), p.getPermission(),
                p.isDestructive(), ToolCatalog.schema(p.getInputSchema()))).toList();
    }

    @PutMapping("/tools/{key}/permission")
    public ToolDto permission(@PathVariable String key, @Valid @RequestBody PermissionRequest r) {
        if (!ToolPolicy.validPermission(r.permission())) {
            throw new com.geomis.common.BusinessException("Permissão deve ser allow, ask ou deny.");
        }
        ToolPermission p = catalog.setPermission(key, r.permission());
        return new ToolDto(p.getToolKey(), p.getServer() == null ? null : p.getServer().getId(), p.getDescription(),
                p.getPermission(), p.isDestructive(), ToolCatalog.schema(p.getInputSchema()));
    }

    @GetMapping("/tools/events")
    public List<EventDto> events(@RequestParam(defaultValue = "50") int limit) {
        return catalog.recentEvents(limit).stream().map(e -> new EventDto(e.getId(), e.getConversationId(),
                e.getToolKey(), e.getArgsSummary(), e.getResultSummary(), e.getStatus(), e.getProvider(),
                e.getModel(), e.getCreatedAt())).toList();
    }

    // ---- aprovações ----

    @GetMapping("/approvals")
    public List<ApprovalDto> approvals(@RequestParam(defaultValue = "30") int limit) {
        approvals.pending(); // expira as vencidas antes de listar
        return approvals.recent(limit).stream().map(a -> new ApprovalDto(a.getId(), a.getConversationId(),
                a.getToolKey(), ToolPolicy.summarize(a.getArgsJson(), 1000), a.getStatus(), a.getResultSummary(),
                a.getCreatedAt(), a.getExpiresAt(), ApprovalSummary.of(a.getToolKey(), a.getArgsJson()))).toList();
    }

    @PostMapping("/approvals/{id}/approve")
    public DecisionDto approve(@PathVariable long id) {
        return new DecisionDto(approvals.approve(id));
    }

    @PostMapping("/approvals/{id}/deny")
    public DecisionDto deny(@PathVariable long id) {
        return new DecisionDto(approvals.deny(id));
    }

    private ServerDto dto(McpServer s, List<ToolPermission> tools) {
        return dto(s, tools, servers.traceStatus(s.getId()));
    }

    private static ServerDto dto(McpServer s, List<ToolPermission> tools, McpTraceStore.Status trace) {
        long count = tools.stream().filter(t -> t.getServer() != null && t.getServer().getId().equals(s.getId())).count();
        return new ServerDto(s.getId(), s.getSlug(), s.getName(), s.getUrl(), s.getAuthType(), s.getAuthHeader(),
                s.getCredentialHint() == null ? null : "••••" + s.getCredentialHint(),
                s.getHeaderNames() == null || s.getHeaderNames().isBlank() ? List.of() : List.of(s.getHeaderNames().split(",")),
                s.getOauthScopes(), s.getOauthAuthorizeUrl(), s.getOauthTokenUrl(), s.isOauthConnected(),
                s.isEnabledWeb(), s.isEnabledWhatsapp(), s.getStatus(), s.getLastError(), s.getLastUsedAt(), count,
                trace.active(), trace.count(), s.getDefaultProject());
    }
}
