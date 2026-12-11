package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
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
    private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z0-9-]{1,60}$");
    /** Cabeçalhos que não podem ser usados como "cabeçalho de autenticação personalizado". */
    private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "content-type", "accept",
            "connection", "transfer-encoding", "mcp-session-id", "mcp-protocol-version", "cookie");
    static final int MAX_SERVERS = 30;
    static final int MAX_TOOLS_PER_SERVER = 200;

    public record CreateInput(String name, String url, String authType, String authHeader, String credential,
                              boolean enabledWeb, boolean enabledWhatsapp) {}

    private final McpServerRepository servers;
    private final ToolPermissionRepository permissions;
    private final CredentialCipher cipher;
    private final UrlGuard.Resolver resolver;

    @org.springframework.beans.factory.annotation.Autowired
    public McpServerService(McpServerRepository servers, ToolPermissionRepository permissions, CredentialCipher cipher) {
        this(servers, permissions, cipher, UrlGuard.DNS);
    }

    McpServerService(McpServerRepository servers, ToolPermissionRepository permissions,
                     CredentialCipher cipher, UrlGuard.Resolver resolver) {
        this.servers = servers;
        this.permissions = permissions;
        this.cipher = cipher;
        this.resolver = resolver;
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
        URI uri = guard(in.url());

        String authType = in.authType() == null ? "none" : in.authType();
        String header = null;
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
            default -> throw new BusinessException("Tipo de autenticação inválido.");
        }

        String slug = ToolPolicy.slug(name);
        String base = slug;
        for (int i = 2; servers.existsBySlug(slug); i++) slug = ToolPolicy.slug(base + "_" + i);

        McpServer s = new McpServer(slug, name, uri.toString(), authType, header);
        s.setScope(in.enabledWeb(), in.enabledWhatsapp());
        s = servers.save(s); // precisa do id para amarrar a credencial (AAD)
        if (!"none".equals(authType)) {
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
        requireCredential(credential);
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
    public McpClient.CallResult call(long serverId, String remoteName, Map<String, Object> args) throws IOException {
        McpServer s = get(serverId);
        McpClient c = client(s);
        c.initialize();
        McpClient.CallResult r = c.callTool(remoteName, args);
        s.touch();
        servers.save(s);
        return r;
    }

    // ---------- interno ----------

    private List<McpClient.RemoteTool> fetchTools(McpServer s) throws IOException {
        McpClient c = client(s);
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

    McpClient client(McpServer s) {
        URI uri = guard(s.getUrl());
        Map<String, String> headers = switch (s.getAuthType()) {
            case "bearer" -> Map.of("Authorization", "Bearer " + cipher.decrypt(s.getCredentialEnc(), aad(s)));
            case "header" -> Map.of(s.getAuthHeader(), cipher.decrypt(s.getCredentialEnc(), aad(s)));
            default -> Map.of();
        };
        return new McpClient(uri, headers, Duration.ofSeconds(60));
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
        return ToolPolicy.summarize(m, 200);
    }
}
