package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.geomis.usuarios.Atual;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Cadastro e chamada de servidores MCP externos. Ver REGRAS.md, seção 12. */
@Service
public class McpServerService {
    private static final Logger log = LoggerFactory.getLogger(McpServerService.class);
    static final String AZURE = "azure_devops";
    static final String AZURE_SLUG = "azure_devops";
    private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z0-9-]{1,60}$");
    /** Cabeçalhos que não podem ser usados como "cabeçalho de autenticação personalizado". */
    private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "content-type", "accept",
            "connection", "transfer-encoding", "mcp-session-id", "mcp-protocol-version", "cookie");
    static final int MAX_SERVERS = 30;
    static final int MAX_TOOLS_PER_SERVER = 200;
    static final int MAX_HEADERS = 10;

    public record Header(String name, String value) {}

    public record OAuthInput(String clientId, String clientSecret, String scopes, String authorizeUrl, String tokenUrl) {}

    public record CreateInput(String name, String url, String authType, String authHeader, String credential,
                              boolean enabledWeb, boolean enabledWhatsapp, List<Header> headers, OAuthInput oauth,
                              String defaultProject) {
        public CreateInput(String name, String url, String authType, String authHeader, String credential,
                           boolean enabledWeb, boolean enabledWhatsapp, List<Header> headers, OAuthInput oauth) {
            this(name, url, authType, authHeader, credential, enabledWeb, enabledWhatsapp, headers, oauth, null);
        }

        /** Sem cabeçalhos múltiplos nem OAuth (bearer, cabeçalho único, nenhuma). */
        public CreateInput(String name, String url, String authType, String authHeader, String credential,
                           boolean enabledWeb, boolean enabledWhatsapp) {
            this(name, url, authType, authHeader, credential, enabledWeb, enabledWhatsapp, null, null);
        }
    }

    private final McpServerRepository servers;
    private final ToolPermissionRepository permissions;
    private final CredentialCipher cipher;
    private final UrlGuard.Resolver resolver;
    private final McpOAuth oauth;
    private final TransactionTemplate tx;
    private final McpTraceStore trace;
    private AzureDevOpsApi.Transport azureTransport = AzureDevOpsApi.HTTP;
    private AzureDevOpsApi.Sleeper azureSleeper = Thread::sleep;

    /** Só para testes: simula a API do Azure DevOps. */
    void useAzure(AzureDevOpsApi.Transport transport, AzureDevOpsApi.Sleeper sleeper) {
        this.azureTransport = transport;
        this.azureSleeper = sleeper;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public McpServerService(McpServerRepository servers, ToolPermissionRepository permissions, CredentialCipher cipher,
                            McpOAuth oauth, PlatformTransactionManager txManager, McpTraceStore trace) {
        this(servers, permissions, cipher, UrlGuard.DNS, oauth, new TransactionTemplate(txManager), trace);
    }

    McpServerService(McpServerRepository servers, ToolPermissionRepository permissions,
                     CredentialCipher cipher, UrlGuard.Resolver resolver, McpOAuth oauth, TransactionTemplate tx,
                     McpTraceStore trace) {
        this.trace = trace;
        this.servers = servers;
        this.permissions = permissions;
        this.cipher = cipher;
        this.resolver = resolver;
        this.oauth = oauth;
        this.tx = tx;
    }

    public List<McpServer> list() {
        return servers.findAllByOrderByIdAsc();
    }

    /** Valida tudo, conecta e lista as ferramentas ANTES de salvar: servidor que não responde não entra. */
    @Transactional
    public McpServer create(CreateInput in) {
        if (servers.count() >= MAX_SERVERS) throw new BusinessException("Limite de " + MAX_SERVERS + " servidores MCP.");
        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty() || name.length() > 80) throw new BusinessException("Informe um nome de até 80 caracteres.");
        String authType = in.authType() == null ? "none" : in.authType();
        boolean azure = AZURE.equals(authType);
        String urlOk = azure ? AzureDevOpsApi.normalizeOrg(in.url()) : guard(in.url()).toString();

        String header = null;
        Map<String, String> headerMap = null;
        OAuthInput oauthIn = null;
        switch (authType) {
            case "none" -> { }
            case "bearer" -> requireCredential(in.credential());
            case "header" -> {
                requireCredential(in.credential());
                header = in.authHeader() == null ? "" : in.authHeader().trim();
                if (!HEADER_NAME.matcher(header).matches() || FORBIDDEN_HEADERS.contains(header.toLowerCase())) {
                    throw new BusinessException("Nome de cabeçalho inválido.");
                }
            }
            case "headers" -> {
                headerMap = validHeaders(in.headers());
                header = String.join(",", headerMap.keySet());
            }
            case "oauth" -> {
                oauthIn = validOauth(in.oauth());
                oauth.checkUrl(oauthIn.authorizeUrl(), "URL de autorização");
                oauth.checkUrl(oauthIn.tokenUrl(), "URL do token");
            }
            case AZURE -> in = azureInput(in);
            default -> throw new BusinessException("Tipo de autenticação inválido.");
        }

        String slug = azure ? AZURE_SLUG : ToolPolicy.slug(name);
        String base = slug;
        for (int i = 2; servers.existsBySlug(slug); i++) slug = ToolPolicy.slug(base + "_" + i);

        McpServer s = new McpServer(slug, name, urlOk, "headers".equals(authType) ? "headers" : authType,
                "headers".equals(authType) ? null : header);
        s.setScope(in.enabledWeb(), in.enabledWhatsapp());
        if (azure) s.setDefaultProject(blank(in.defaultProject()) ? null : in.defaultProject().trim());
        s = servers.save(s); // precisa do id para amarrar a credencial (AAD)
        if ("headers".equals(authType)) {
            s.setHeaderNames(header);
            s.setCredential(cipher.encrypt(MiniJson.stringify(headerMap), aad(s)), null);
        } else if ("oauth".equals(authType)) {
            s.setOauth(cipher.encrypt(oauthIn.clientId(), McpOAuth.aad(s, "client_id")),
                    cipher.encrypt(oauthIn.clientSecret(), McpOAuth.aad(s, "client_secret")),
                    oauthIn.scopes(), oauthIn.authorizeUrl(), oauthIn.tokenUrl());
            s.setCredential(null, CredentialCipher.hint(oauthIn.clientSecret()));
            // Ainda não dá para listar ferramentas: falta o dono autorizar. O servidor fica "needs_auth" até o retorno.
            s.markNeedsAuth("Falta autorizar. Clique em Autorizar para conectar a conta.");
            log.info("MCP OAuth cadastrado, aguardando autorização: {}", slug);
            return s;
        } else if (!"none".equals(authType)) {
            s.setCredential(cipher.encrypt(in.credential().trim(), aad(s)), CredentialCipher.hint(in.credential().trim()));
        }

        List<McpClient.RemoteTool> tools;
        try {
            tools = fetchTools(s);
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui conectar: " + safeMessage(e));
        }
        syncTools(s, tools);
        s.markOk();
        log.info("MCP cadastrado: {} ({} ferramentas)", slug, tools.size());
        return s;
    }

    /** Relê as ferramentas. Novas entram com a permissão padrão; as existentes mantêm a escolha do dono. */
    @Transactional
    public McpServer refresh(long id) {
        McpServer s = get(id);
        try {
            syncTools(s, fetchTools(s));
            s.markOk();
        } catch (McpOAuth.ReauthException e) {
            s.markNeedsAuth(e.getMessage()); // não lança: lançar desfaria a gravação do status (precisa Reconectar)
        } catch (IOException | RuntimeException e) {
            s.markError(safeMessage(e));
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui atualizar: " + safeMessage(e));
        }
        return s;
    }

    @Transactional
    public McpServer setScope(long id, boolean web, boolean whatsapp) {
        McpServer s = get(id);
        s.setScope(web, whatsapp);
        return s;
    }

    @Transactional
    public McpServer replaceCredential(long id, String credential) {
        McpServer s = get(id);
        if ("none".equals(s.getAuthType())) throw new BusinessException("Este servidor não usa credencial.");
        if ("oauth".equals(s.getAuthType()) || "headers".equals(s.getAuthType())) {
            throw new BusinessException("Este servidor tem mais de um segredo: remova e cadastre de novo.");
        }
        if (AZURE.equals(s.getAuthType())) credential = AzureDevOpsApi.validPat(credential);
        else requireCredential(credential);
        s.setCredential(cipher.encrypt(credential.trim(), aad(s)), CredentialCipher.hint(credential.trim()));
        return s;
    }

    @Transactional
    public void delete(long id) {
        McpServer s = get(id);
        servers.delete(s); // ferramentas saem junto (ON DELETE CASCADE)
    }

    /** Chama a ferramenta no servidor. A URL é checada de novo (o DNS pode ter mudado desde o cadastro). */
    // Sem @Transactional: não segura conexão do banco durante a chamada HTTP
    public McpClient.CallResult call(long serverId, String remoteName, Map<String, Object> args, boolean approved,
                                     Long approvalId) throws IOException {
        McpServer s = get(serverId);
        if (AZURE.equals(s.getAuthType())) {
            McpClient.CallResult r = azure(s).call(remoteName, args);
            s.touch();
            servers.save(s);
            return r;
        }
        McpClient c = client(s, approved ? "pós-aprovação" : "chat");
        c.setElicitationHandler(approved ? McpElicitation.approved(approvalId) : McpElicitation.unapproved());
        c.initialize();
        McpClient.CallResult r = c.callTool(remoteName, args);
        s.touch();
        servers.save(s);
        return r;
    }

    // ---------- Azure DevOps ----------

    /**
     * Ao subir (deploy novo): o catálogo do Azure DevOps é fixo no código, então é regravado para cada dono sem rede
     * nem credencial. Ferramenta nova entra com a permissão padrão; as existentes mantêm a escolha do dono.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void syncAzureCatalogs() {
        for (String owner : Atual.sistema(permissions::owners)) {
            try {
                Atual.como(owner, () -> tx.executeWithoutResult(st -> {
                    for (McpServer s : servers.findAllByOrderByIdAsc()) {
                        if (AZURE.equals(s.getAuthType())) syncTools(s, AzureDevOps.tools());
                    }
                }));
            } catch (Exception e) {
                log.warn("Ferramentas do Azure DevOps de um usuário não sincronizadas: {}", e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Azure DevOps: confere a chamada (campos obrigatórios, tipos, valores permitidos) ANTES de pedir aprovação ao dono.
     * Lança BusinessException com todos os problemas. Devolve true se a chamada não precisa de aprovação (validar_apenas).
     */
    public boolean preflight(long serverId, String remoteName, Map<String, Object> args) throws IOException {
        McpServer s = get(serverId);
        return AZURE.equals(s.getAuthType()) && azure(s).preflight(remoteName, args);
    }

    /** "Testar conexão": lista os projetos que o PAT acessa. */
    public List<String> testAzure(long id) {
        McpServer s = get(id);
        if (!AZURE.equals(s.getAuthType())) throw new BusinessException("Este servidor não é do Azure DevOps.");
        try {
            return azure(s).testarConexao();
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui conectar: " + safeMessage(e));
        }
    }

    private AzureDevOps azure(McpServer s) {
        String pat = cipher.decrypt(s.getCredentialEnc(), aad(s));
        return new AzureDevOps(new AzureDevOpsApi(s.getUrl(), pat, azureTransport, azureSleeper), s.getDefaultProject());
    }

    private static CreateInput azureInput(CreateInput in) {
        String pat = AzureDevOpsApi.validPat(in.credential());
        String project = in.defaultProject() == null ? null : in.defaultProject().trim();
        if (project != null && (project.length() > 200 || project.chars().anyMatch(Character::isISOControl))) {
            throw new BusinessException("Projeto padrão inválido.");
        }
        return new CreateInput(in.name(), in.url(), in.authType(), in.authHeader(), pat, in.enabledWeb(), in.enabledWhatsapp(),
                null, null, project);
    }

    // ---------- OAuth ----------

    /** URL da tela de consentimento. O painel manda o próprio endereço de retorno (/api/mcp-oauth/callback). */
    public String oauthStart(long id, String redirectUri) {
        return oauth.start(get(id), redirectUri);
    }

    /**
     * Retorno do navegador (sem sessão: quem vale é o state de uso único, que já amarra ao dono e ao servidor).
     * Troca o código por tokens e lê as ferramentas. Roda como o dono do servidor.
     */
    public String oauthCallback(String code, String state, String error) {
        McpOAuth.Pending p = oauth.consumeState(state)
                .orElseThrow(() -> new BusinessException("Link de autorização inválido ou expirado. Tente Autorizar de novo."));
        // A falha é gravada (status/erro) e só depois lançada: lançar dentro da transação desfaria a gravação.
        RuntimeException[] falha = new RuntimeException[1];
        String nome = Atual.como(p.owner(), () -> tx.execute(status -> {
            McpServer s = get(p.serverId());
            try {
                if (error != null && !error.isBlank()) {
                    throw new McpOAuth.ReauthException("Autorização não concedida (" + ToolPolicy.summarize(error, 60) + ").");
                }
                if (code == null || code.isBlank() || code.length() > 2048) throw new BusinessException("Código de autorização ausente.");
                oauth.exchangeCode(s, code, p);
                syncTools(s, fetchTools(s));
                s.markOk();
                log.info("MCP OAuth conectado: {}", s.getSlug());
            } catch (McpOAuth.ReauthException e) {
                s.markNeedsAuth(e.getMessage());
                falha[0] = e;
            } catch (IOException | RuntimeException e) {
                s.markError(safeMessage(e));
                falha[0] = e instanceof BusinessException b ? b
                        : new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui conectar: " + safeMessage(e));
            }
            return s.getName();
        }));
        if (falha[0] != null) throw falha[0];
        return nome;
    }

    // ---------- interno ----------

    private static OAuthInput validOauth(OAuthInput o) {
        if (o == null) throw new BusinessException("Informe os dados do OAuth.");
        String id = o.clientId() == null ? "" : o.clientId().trim();
        String secret = o.clientSecret() == null ? "" : o.clientSecret().trim();
        if (id.isEmpty() || id.length() > 500) throw new BusinessException("Informe o Client ID.");
        if (secret.isEmpty() || secret.length() > 500) throw new BusinessException("Informe o Client Secret.");
        if (id.chars().anyMatch(Character::isISOControl) || secret.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException("Client ID/Secret inválido.");
        }
        String authorize = blank(o.authorizeUrl()) ? McpOAuth.DEFAULT_AUTHORIZE_URL : o.authorizeUrl().trim();
        String token = blank(o.tokenUrl()) ? McpOAuth.DEFAULT_TOKEN_URL : o.tokenUrl().trim();
        return new OAuthInput(id, secret, McpOAuth.normalizeScopes(o.scopes(), authorize), authorize, token);
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    /** Vários cabeçalhos próprios: nome válido, sem repetir, sem proibidos, valor sem quebra de linha. */
    static Map<String, String> validHeaders(List<Header> list) {
        if (list == null || list.isEmpty()) throw new BusinessException("Informe ao menos um cabeçalho.");
        if (list.size() > MAX_HEADERS) throw new BusinessException("Até " + MAX_HEADERS + " cabeçalhos.");
        Map<String, String> out = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (Header h : list) {
            String n = h == null || h.name() == null ? "" : h.name().trim();
            if (!HEADER_NAME.matcher(n).matches() || FORBIDDEN_HEADERS.contains(n.toLowerCase())
                    || n.toLowerCase().startsWith("content-") || n.toLowerCase().startsWith("mcp-")) {
                throw new BusinessException("Nome de cabeçalho inválido.");
            }
            if (!seen.add(n.toLowerCase())) throw new BusinessException("Cabeçalho repetido: " + n + ".");
            requireCredential(h.value());
            out.put(n, h.value().trim());
        }
        return out;
    }

    private List<McpClient.RemoteTool> fetchTools(McpServer s) throws IOException {
        if (AZURE.equals(s.getAuthType())) {
            azure(s).testarConexao(); // valida URL, PAT e escopo mínimo (lista os projetos)
            return AzureDevOps.tools();
        }
        McpClient c = client(s, "reconexão");
        c.initialize();
        List<McpClient.RemoteTool> tools = c.listTools();
        if (tools.size() > MAX_TOOLS_PER_SERVER) tools = tools.subList(0, MAX_TOOLS_PER_SERVER);
        return tools;
    }

    private void syncTools(McpServer s, List<McpClient.RemoteTool> tools) {
        Map<String, ToolPermission> existing = permissions.findByServerId(s.getId()).stream()
                .collect(Collectors.toMap(ToolPermission::getToolKey, Function.identity()));
        Set<String> seen = new HashSet<>();
        for (McpClient.RemoteTool t : tools) {
            String key = ToolPolicy.toolKey(s.getSlug(), t.name());
            if (!seen.add(key)) continue;
            ToolPermission p = existing.remove(key);
            if (p == null) {
                p = new ToolPermission(key, s, t.name(),
                        ToolPolicy.defaultPermission(t.name(), t.readOnlyHint(), t.destructiveHint()),
                        ToolPolicy.looksDestructive(t.name(), t.readOnlyHint(), t.destructiveHint()));
            }
            p.describe(t.description(), MiniJson.stringify(t.inputSchema()));
            permissions.save(p);
        }
        permissions.deleteAll(existing.values());
    }

    // ---------- diagnóstico temporário (REGRAS.md 12.5) ----------

    public McpTraceStore.Status traceStatus(long id) {
        return trace.status(get(id).getId());
    }

    public McpTraceStore.Status traceEnable(long id) {
        long sid = get(id).getId();
        trace.enable(sid);
        return trace.status(sid);
    }

    public List<McpTraceStore.Entry> traceList(long id) {
        return trace.list(get(id).getId());
    }

    public void traceClear(long id) {
        trace.clear(get(id).getId());
    }

    /** Cliente único de MCP: TODO caminho (chat, pós-aprovação, reconexão) passa por aqui e declara elicitation.form. */
    McpClient client(McpServer s, String path) {
        McpClient c = client(s);
        if (trace.active(s.getId(), s.getSlug())) {
            long sid = s.getId();
            c.setTrace(path, e -> trace.record(sid, e));
        }
        return c;
    }

    McpClient client(McpServer s) {
        URI uri = guard(s.getUrl());
        Map<String, String> headers = switch (s.getAuthType()) {
            case "bearer" -> Map.of("Authorization", "Bearer " + cipher.decrypt(s.getCredentialEnc(), aad(s)));
            case "header" -> Map.of(s.getAuthHeader(), cipher.decrypt(s.getCredentialEnc(), aad(s)));
            case "headers" -> decryptHeaders(s);
            case "oauth" -> Map.of("Authorization", "Bearer " + oauthToken(s));
            default -> Map.of();
        };
        return new McpClient(uri, headers, Duration.ofSeconds(60));
    }

    private Map<String, String> decryptHeaders(McpServer s) {
        Map<String, String> out = new LinkedHashMap<>();
        MiniJson.parseObject(cipher.decrypt(s.getCredentialEnc(), aad(s))).forEach((k, v) -> out.put(k, String.valueOf(v)));
        return out;
    }

    /** Token válido (renovado sozinho). Refresh recusado: o servidor passa a "needs_auth" e o painel mostra Reconectar. */
    private String oauthToken(McpServer s) {
        try {
            return oauth.accessToken(s);
        } catch (McpOAuth.ReauthException e) {
            s.markNeedsAuth(e.getMessage());
            servers.save(s);
            throw e;
        }
    }

    private URI guard(String url) {
        try {
            return UrlGuard.check(url, resolver);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }

    private McpServer get(long id) {
        return servers.findById(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Servidor MCP não encontrado."));
    }

    private static String aad(McpServer s) {
        return "mcp_server:" + s.getId();
    }

    private static void requireCredential(String c) {
        if (c == null || c.isBlank() || c.length() > 4000) throw new BusinessException("Informe a credencial.");
        if (c.chars().anyMatch(ch -> ch == '\r' || ch == '\n')) throw new BusinessException("Credencial inválida.");
    }

    /** Mensagem de erro sem eco de credencial. */
    static String safeMessage(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return ToolPolicy.summarize(m, 700);
    }
}
