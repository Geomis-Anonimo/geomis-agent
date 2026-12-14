package com.geomis.tools;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cliente MCP mínimo (transporte Streamable HTTP, JSON-RPC 2.0): initialize, tools/list e tools/call.
 * Sem dependência de Spring. A credencial vai só no cabeçalho, nunca para o modelo.
 * Não segue redirecionamento (evita SSRF por redirect) e limita o tamanho da resposta.
 */
public class McpClient {
    /** Revisão mais recente suportada: é a que define elicitation { form: {} }. O servidor pode negociar uma anterior. */
    public static final String PROTOCOL_VERSION = "2025-11-25";
    /** Revisão stateless (capabilities em cada requisição); usada só como fallback do -32021. */
    public static final String STATELESS_PROTOCOL_VERSION = "2026-07-28";
    static final int MAX_RESPONSE_CHARS = 2_000_000;
    static final int MAX_INPUT_ROUNDS = 3;
    static final String META_PREFIX = "io.modelcontextprotocol/";
    /** Versões que este cliente sabe falar, da mais nova para a mais antiga. */
    static final List<String> IMPLEMENTED_VERSIONS = List.of(STATELESS_PROTOCOL_VERSION, "2025-11-25", "2025-06-18",
            "2025-03-26", "2024-11-05");
    /** Servidores já identificados como stateless (por URL), para pular o initialize nas próximas conexões. */
    private static final java.util.Set<String> STATELESS_SERVERS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static void forgetStatelessServers() { STATELESS_SERVERS.clear(); }

    /** Erro JSON-RPC do servidor, com o código (ex.: -32021 confirmação exigida, -32020 cabeçalho divergente). */
    public static class McpRpcException extends IOException {
        private final Long code;
        private final List<String> supported;
        McpRpcException(Long code, String message) { this(code, message, List.of()); }
        McpRpcException(Long code, String message, List<String> supported) {
            super(message);
            this.code = code;
            this.supported = supported == null ? List.of() : supported;
        }
        public Long code() { return code; }
        /** Versões do protocolo que o servidor aceita (data.supported do -32022); vazio se não veio. */
        public List<String> supported() { return supported; }
    }

    public record RemoteTool(String name, String description, Map<String, Object> inputSchema,
                             Boolean readOnlyHint, Boolean destructiveHint) {}

    /**
     * @param log             histórico das elicitations (recebida, resposta, quem confirmou, quando); sem tokens
     * @param pendingApproval mensagem de uma elicitation que NÃO foi aceita por faltar aprovação do dono (ou null)
     */
    public record CallResult(String text, boolean isError, List<String> log, String pendingApproval) {
        public CallResult(String text, boolean isError) { this(text, isError, List.of(), null); }
    }

    /** Resposta a uma requisição elicitation/create. content só vai quando action = accept. */
    public record ElicitationDecision(String action, Map<String, Object> content, String note) {}

    /** Quem responde às elicitations vindas do servidor durante um tools/call. */
    public interface ElicitationHandler {
        ElicitationDecision handle(String message, Map<String, Object> requestedSchema);
    }

    private final URI uri;
    private final Map<String, String> headers;
    private final HttpClient http;
    private final Duration timeout;
    private final AtomicLong ids = new AtomicLong(1);
    private String sessionId;
    /** Modo 2026-07-28: sem initialize/sessão; _meta e cabeçalhos em toda requisição. Falso = modo legado. */
    private boolean stateless;
    private String protocolVersion = PROTOCOL_VERSION; // vira a versão negociada depois do initialize
    private String tracePath;
    private java.util.function.Consumer<McpTraceStore.Entry> trace;
    private ElicitationHandler elicitationHandler;
    private final List<String> elicitationLog = new ArrayList<>();
    private String unresolved; // erro claro quando a elicitation foi cancelada por falta de dado/aprovação
    private String pendingApproval;
    private int traceStatus;

    public McpClient(URI uri, Map<String, String> headers, Duration timeout) {
        this.uri = uri;
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public void setElicitationHandler(ElicitationHandler h) { this.elicitationHandler = h; }

    /** Liga o diagnóstico temporário (REGRAS.md 12.5). path: chat | pós-aprovação | reconexão. */
    public void setTrace(String path, java.util.function.Consumer<McpTraceStore.Entry> sink) {
        this.tracePath = path;
        this.trace = sink;
    }

    public String protocolVersion() { return protocolVersion; }

    public boolean isStateless() { return stateless; }

    private void useStateless(String reason) {
        stateless = true;
        protocolVersion = STATELESS_PROTOCOL_VERSION;
        sessionId = null;
        STATELESS_SERVERS.add(uri.toString());
        traceNote("versão escolhida: " + STATELESS_PROTOCOL_VERSION + " (stateless) — motivo: " + reason);
    }

    private void useLegacy(String version, String reason) {
        stateless = false;
        protocolVersion = version;
        STATELESS_SERVERS.remove(uri.toString());
        traceNote("versão escolhida: " + version + " (legado) — motivo: " + reason);
    }

    private void traceMessage(String direction, String json, Integer status, String sessionHeader) {
        if (trace == null) return;
        String method = null;
        String id = null;
        try {
            Map<String, Object> m = MiniJson.parseObject(json.trim());
            method = m.get("method") instanceof String s ? s : null;
            id = m.get("id") == null ? null : String.valueOf(m.get("id"));
        } catch (RuntimeException ignored) {
            // corpo que não é JSON-RPC: guarda assim mesmo
        }
        trace.accept(new McpTraceStore.Entry(OffsetDateTime.now(), tracePath, direction, method, id, status,
                protocolVersion, sessionHeader != null ? sessionHeader : sessionId, McpTraceStore.sanitize(json)));
    }

    public void initialize() throws IOException {
        if (STATELESS_SERVERS.contains(uri.toString())) {
            useStateless("servidor já identificado como stateless (sem initialize)");
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of("elicitation", Map.of("form", Map.of())));
        params.put("clientInfo", Map.of("name", "geomis-agent", "version", "0.1"));
        Map<String, Object> result;
        try {
            result = request("initialize", params);
        } catch (McpRpcException e) {
            if (e.code() != null && e.code() == -32022 && e.supported().contains(STATELESS_PROTOCOL_VERSION)) {
                useStateless("-32022 no initialize com supported=" + e.supported());
                return;
            }
            throw e;
        }
        // Versão negociada: vai no cabeçalho MCP-Protocol-Version de todas as requisições seguintes.
        if (result.get("protocolVersion") instanceof String v && !v.isBlank() && v.length() <= 20) protocolVersion = v;
        if (result.get("serverInfo") instanceof Map<?, ?> si && "StatelessServer".equals(si.get("name"))) {
            useStateless("serverInfo.name = StatelessServer");
            return;
        }
        notify("notifications/initialized");
    }

    @SuppressWarnings("unchecked")
    public List<RemoteTool> listTools() throws IOException {
        List<RemoteTool> out = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            Map<String, Object> params = cursor == null ? Map.of() : Map.of("cursor", cursor);
            Map<String, Object> res = request("tools/list", params);
            Object tools = res.get("tools");
            if (tools instanceof List<?> list) {
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> t) || !(t.get("name") instanceof String name)) continue;
                    Object schema = t.get("inputSchema");
                    Map<String, Object> ann = t.get("annotations") instanceof Map<?, ?> a ? (Map<String, Object>) a : Map.of();
                    out.add(new RemoteTool(name,
                            t.get("description") instanceof String d ? d : "",
                            schema instanceof Map<?, ?> s ? (Map<String, Object>) s : Map.of("type", "object"),
                            ann.get("readOnlyHint") instanceof Boolean b ? b : null,
                            ann.get("destructiveHint") instanceof Boolean b2 ? b2 : null));
                }
            }
            cursor = res.get("nextCursor") instanceof String c && !c.isBlank() ? c : null;
        } while (cursor != null && ++pages < 20);
        return out;
    }

    public CallResult callTool(String name, Map<String, Object> args) throws IOException {
        Map<String, Object> res;
        try {
            res = callWithInputRounds(name, args);
        } catch (McpRpcException e) {
            if (e.code() != null && e.code() == -32021 && !STATELESS_PROTOCOL_VERSION.equals(protocolVersion)) {
                // Fallback: servidor ainda exige confirmação mesmo com _meta; tenta a revisão stateless sem initialize.
                traceNote("fallback -32021: tentando protocolVersion " + STATELESS_PROTOCOL_VERSION + " sem initialize");
                useStateless("-32021 (confirmação exigida) em " + protocolVersion);
                try {
                    res = callWithInputRounds(name, args);
                    traceNote("fallback funcionou com protocolVersion " + STATELESS_PROTOCOL_VERSION);
                } catch (IOException e2) {
                    traceNote("fallback não funcionou: " + e2.getMessage());
                    return failed(e2);
                }
            } else {
                return failed(e);
            }
        } catch (IOException e) {
            return failed(e);
        }
        if (res == null) { // cancelado/pendente durante input_required
            return new CallResult(unresolved != null ? unresolved : "O servidor pediu confirmação: " + pendingApproval,
                    true, List.copyOf(elicitationLog), pendingApproval);
        }
        StringBuilder sb = new StringBuilder();
        if (res.get("content") instanceof List<?> content) {
            for (Object o : content) {
                if (o instanceof Map<?, ?> c) {
                    if ("text".equals(c.get("type")) && c.get("text") instanceof String t) sb.append(t).append('\n');
                    else if (c.get("type") instanceof String type) sb.append("[conteúdo ").append(type).append(" omitido]\n");
                }
            }
        }
        if (sb.length() == 0 && res.get("structuredContent") != null) {
            sb.append(MiniJson.stringify(res.get("structuredContent")));
        }
        boolean isError = Boolean.TRUE.equals(res.get("isError"));
        String text = sb.toString().trim();
        if (isError && unresolved != null) text = unresolved;
        return new CallResult(text, isError, List.copyOf(elicitationLog), pendingApproval);
    }

    private CallResult failed(IOException e) throws IOException {
        if (unresolved != null || pendingApproval != null) {
            return new CallResult(unresolved != null ? unresolved : "O servidor pediu confirmação: " + pendingApproval,
                    true, List.copyOf(elicitationLog), pendingApproval);
        }
        throw e;
    }

    /**
     * tools/call com o fluxo stateless (resultType = input_required): reenvia com inputResponses + requestState.
     * Devolve null se a confirmação foi cancelada (unresolved/pendingApproval preenchidos).
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> callWithInputRounds(String name, Map<String, Object> args) throws IOException {
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("name", name);
        base.put("arguments", args == null ? Map.of() : args);
        Map<String, Object> params = new LinkedHashMap<>(base);
        for (int round = 0; ; round++) {
            Map<String, Object> res = request("tools/call", params);
            Object rt = res.get("resultType");
            if (!("input_required".equals(rt) || "inputRequired".equals(rt))) return res;
            Object req = res.get("inputRequests");
            String state = res.get("requestState") instanceof String st ? st : null;
            traceNote("resultType=" + rt + " inputRequests=" + (req instanceof Map<?, ?> rm ? rm.keySet() : req)
                    + " requestState=" + truncate(state));
            if (round >= MAX_INPUT_ROUNDS) {
                throw new IOException("O servidor MCP pediu confirmação mais de " + MAX_INPUT_ROUNDS + " vezes seguidas");
            }
            if (!(req instanceof Map<?, ?> reqs) || reqs.isEmpty()) {
                throw new IOException("O servidor MCP pediu dados (input_required) sem inputRequests");
            }
            Map<String, Object> responses = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : reqs.entrySet()) {
                Map<String, Object> ir = e.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
                if (!"elicitation/create".equals(ir.get("method"))) {
                    throw new IOException("O servidor MCP pediu algo que o cliente não suporta: " + ir.get("method"));
                }
                Map<String, Object> p = ir.get("params") instanceof Map<?, ?> pm ? (Map<String, Object>) pm : Map.of();
                ElicitationDecision d = decide(p);
                if (!"accept".equals(d.action())) return null;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("action", "accept");
                r.put("content", d.content() == null ? Map.of() : d.content());
                responses.put(String.valueOf(e.getKey()), r);
            }
            params = new LinkedHashMap<>(base);
            params.put("inputResponses", responses);
            if (state != null) params.put("requestState", state);
            traceNote("reenvio tools/call (rodada " + (round + 2) + ") com inputResponses=" + responses.keySet()
                    + " requestState=" + truncate(state));
        }
    }

    private static String truncate(String s) {
        if (s == null) return "(nenhum)";
        return s.length() <= 24 ? s : s.substring(0, 24) + "…(" + s.length() + " chars)";
    }

    /** Aplica a política (handler), registra no histórico e marca pendência/erro quando não aceita. */
    private ElicitationDecision decide(Map<String, Object> p) {
        String message = p.get("message") instanceof String s ? s : "";
        @SuppressWarnings("unchecked")
        Map<String, Object> schema = p.get("requestedSchema") instanceof Map<?, ?> sm ? (Map<String, Object>) sm : Map.of();
        ElicitationDecision d = elicitationHandler == null
                ? new ElicitationDecision("cancel", null, "sem tratador de confirmação")
                : elicitationHandler.handle(message, schema);
        String action = d.action();
        elicitationLog.add(OffsetDateTime.now() + " elicitation recebida: \""
                + bodyHintText(message) + "\" → respondida: " + action + (d.note() == null ? "" : " (" + d.note() + ")"));
        traceNote("elicitation: mensagem=\"" + bodyHintText(message) + "\" requestedSchema=" + MiniJson.stringify(schema)
                + " → action=" + action + (d.content() == null ? "" : " content=" + MiniJson.stringify(d.content()))
                + (d.note() == null ? "" : " motivo=" + d.note()));
        if (!"accept".equals(action)) {
            if (d.note() != null && (d.note().startsWith("campos:") || d.note().startsWith("ambíguo:"))) {
                unresolved = "não executada: servidor pediu confirmação que o Geomis não soube responder — \""
                        + message + "\" — " + d.note();
            } else if (d.note() != null && d.note().startsWith("sem aprovação")) {
                pendingApproval = message;
            }
        }
        return d;
    }

    private void traceNote(String text) {
        if (trace == null) return;
        trace.accept(new McpTraceStore.Entry(OffsetDateTime.now(), tracePath, "nota", null, null, null,
                protocolVersion, sessionId, McpTraceStore.sanitize(text)));
    }

    // ---------- transporte ----------

    /** Envia a requisição; em -32022 com data.supported repete UMA vez na versão mais nova que o cliente implementa. */
    private Map<String, Object> request(String method, Map<String, Object> params) throws IOException {
        try {
            return requestOnce(method, params);
        } catch (McpRpcException e) {
            if (e.code() == null || e.code() != -32022 || "initialize".equals(method)) throw e;
            String pick = IMPLEMENTED_VERSIONS.stream().filter(e.supported()::contains).findFirst().orElse(null);
            if (pick == null || pick.equals(protocolVersion)) throw e;
            String reason = "-32022 (versão " + protocolVersion + " recusada) supported=" + e.supported();
            if (STATELESS_PROTOCOL_VERSION.equals(pick)) useStateless(reason); else useLegacy(pick, reason);
            return requestOnce(method, params);
        }
    }

    private Map<String, Object> requestOnce(String method, Map<String, Object> params) throws IOException {
        long id = ids.getAndIncrement();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("jsonrpc", "2.0");
        msg.put("id", id);
        msg.put("method", method);
        if (!"initialize".equals(method)) params = withMeta(params);
        msg.put("params", params);
        String sent = MiniJson.stringify(msg);
        String mcpName = "tools/call".equals(method) && params.get("name") instanceof String n ? n : null;
        traceMessage("enviado", sent, null, null);
        if (!"initialize".equals(method)) {
            traceNote("cabeçalhos: MCP-Protocol-Version=" + protocolVersion + " Mcp-Method=" + method
                    + (mcpName != null ? " Mcp-Name=" + mcpName : ""));
        }
        HttpResponse<InputStream> resp = send(sent, HttpResponse.BodyHandlers.ofInputStream(), method, mcpName);

        String sid = resp.headers().firstValue("Mcp-Session-Id").orElse(null);
        if (sid != null && !stateless) sessionId = sid;
        traceStatus = resp.statusCode();

        if (resp.statusCode() == 401 || resp.statusCode() == 403) {
            closeQuietly(resp.body());
            traceMessage("recebido", "", resp.statusCode(), sid);
            throw new IOException("Não autorizado pelo servidor MCP (" + resp.statusCode() + ")");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            String errBody = readLimited(resp.body());
            traceMessage("recebido", errBody, resp.statusCode(), sid);
            Long code = errorCode(errBody);
            if (code != null && code == -32020) {
                traceNote("-32020 (cabeçalho × corpo divergente): enviado Mcp-Method=" + method
                        + (mcpName != null ? " Mcp-Name=" + mcpName : "") + " MCP-Protocol-Version=" + protocolVersion);
            }
            String msgText = "Servidor MCP respondeu " + resp.statusCode() + " (" + method + ")" + errorDetail(errBody);
            if (code != null) throw new McpRpcException(code, msgText, supportedVersions(errBody));
            throw new IOException(msgText);
        }

        String type = resp.headers().firstValue("Content-Type").orElse("");
        Map<String, Object> rpc;
        if (type.contains("text/event-stream")) {
            rpc = readSse(resp.body(), id);
        } else {
            String raw = readLimited(resp.body());
            traceMessage("recebido", raw, resp.statusCode(), sid);
            rpc = MiniJson.parseObject(raw);
        }
        if (rpc.get("error") instanceof Map<?, ?> err) {
            Long code = err.get("code") instanceof Number n ? n.longValue() : null;
            throw new McpRpcException(code, rpcError(err), supportedFrom(err));
        }
        if (!(rpc.get("result") instanceof Map<?, ?> result)) throw new IOException("Resposta do MCP sem resultado");
        @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) result;
        return r;
    }

    /** Código JSON-RPC de um corpo de erro HTTP, ou null. */
    static Long errorCode(String body) {
        if (body == null || !body.trim().startsWith("{")) return null;
        try {
            if (MiniJson.parseObject(body.trim()).get("error") instanceof Map<?, ?> err && err.get("code") instanceof Number n) {
                return n.longValue();
            }
        } catch (RuntimeException ignored) {
            // não é JSON-RPC
        }
        return null;
    }

    /** data.supported de um corpo de erro HTTP JSON-RPC (lista vazia se não houver). */
    static List<String> supportedVersions(String body) {
        if (body == null || !body.trim().startsWith("{")) return List.of();
        try {
            if (MiniJson.parseObject(body.trim()).get("error") instanceof Map<?, ?> err) return supportedFrom(err);
        } catch (RuntimeException ignored) {
            // não é JSON-RPC
        }
        return List.of();
    }

    private static List<String> supportedFrom(Map<?, ?> err) {
        List<String> out = new ArrayList<>();
        if (err.get("data") instanceof Map<?, ?> d && d.get("supported") instanceof List<?> l) {
            for (Object o : l) if (o instanceof String v && v.length() <= 20) out.add(v);
        }
        return out;
    }

    /** Modo stateless: mescla o _meta de toda requisição; chaves de outros autores são preservadas. Modo legado: não mexe. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> withMeta(Map<String, Object> params) {
        if (!stateless) return params;
        Map<String, Object> out = new LinkedHashMap<>(params);
        Map<String, Object> meta = out.get("_meta") instanceof Map<?, ?> m
                ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
        meta.put(META_PREFIX + "protocolVersion", protocolVersion);
        meta.put(META_PREFIX + "clientInfo", Map.of("name", "geomis-agent", "version", "0.1"));
        meta.put(META_PREFIX + "clientCapabilities", Map.of("elicitation", Map.of("form", Map.of())));
        out.put("_meta", meta);
        return out;
    }

    /** "Erro do MCP (código -32021): mensagem" a partir de um objeto error do JSON-RPC. */
    static String rpcError(Map<?, ?> err) {
        Object code = err.get("code");
        return "Erro do MCP" + (code != null ? " (código " + code + ")" : "") + ": " + bodyHintText(String.valueOf(err.get("message")));
    }

    /** Detalhe de um corpo de erro HTTP: se for JSON-RPC mostra code + message; senão um trecho do corpo. */
    static String errorDetail(String body) {
        if (body != null && body.trim().startsWith("{")) {
            try {
                if (MiniJson.parseObject(body.trim()).get("error") instanceof Map<?, ?> err) {
                    return " — " + rpcError(err);
                }
            } catch (RuntimeException ignored) {
                // não é JSON-RPC: cai no trecho do corpo
            }
        }
        return bodyHint(body);
    }

    private static String bodyHintText(String t) {
        String h = bodyHint(t);
        return h.isEmpty() ? "" : h.substring(2);
    }

    private static String readLimited(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() > MAX_RESPONSE_CHARS) throw new IOException("Resposta do MCP grande demais");
            }
            return sb.toString();
        }
    }

    private static void closeQuietly(InputStream in) {
        try { in.close(); } catch (IOException ignored) { }
    }

    /** Lê o stream SSE aos poucos: responde pedidos do servidor (elicitation) e para na resposta do id esperado. */
    private Map<String, Object> readSse(InputStream in, long id) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder data = new StringBuilder();
            long total = 0;
            String line;
            while ((line = r.readLine()) != null) {
                total += line.length() + 1;
                if (total > MAX_RESPONSE_CHARS) throw new IOException("Resposta do MCP grande demais");
                if (line.startsWith("data:")) {
                    data.append(line.substring(5).stripLeading()).append('\n');
                } else if (line.isEmpty() && data.length() > 0) {
                    Map<String, Object> m = dispatch(data.toString(), id);
                    data.setLength(0);
                    if (m != null) return m;
                }
            }
            if (data.length() > 0) {
                Map<String, Object> m = dispatch(data.toString(), id);
                if (m != null) return m;
            }
        }
        throw new IOException("Resposta SSE do MCP sem a mensagem esperada");
    }

    /** Devolve a mensagem se for a resposta esperada; trata pedidos do servidor; ignora o resto. */
    private Map<String, Object> dispatch(String json, long id) throws IOException {
        traceMessage("recebido", json, traceStatus, null);
        Map<String, Object> m;
        try {
            m = MiniJson.parseObject(json.trim());
        } catch (IllegalArgumentException e) {
            return null; // evento que não é JSON-RPC
        }
        Object mid = m.get("id");
        if (m.get("method") instanceof String method && mid != null) {
            answerServerRequest(method, mid, m.get("params"));
            return null;
        }
        return mid instanceof Number n && n.longValue() == id ? m : null;
    }

    @SuppressWarnings("unchecked")
    private void answerServerRequest(String method, Object rid, Object params) throws IOException {
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("jsonrpc", "2.0");
        reply.put("id", rid);
        if ("elicitation/create".equals(method)) {
            Map<String, Object> p = params instanceof Map<?, ?> pm ? (Map<String, Object>) pm : Map.of();
            ElicitationDecision d = decide(p);
            String action = d.action();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("action", action);
            if ("accept".equals(action)) result.put("content", d.content() == null ? Map.of() : d.content());
            reply.put("result", result);
        } else {
            reply.put("error", Map.of("code", -32601, "message", "Método não suportado pelo cliente: " + method));
        }
        String replyJson = MiniJson.stringify(reply);
        traceMessage("enviado", replyJson, null, null);
        HttpResponse<String> resp = post(replyJson);
        traceMessage("recebido", resp.body(), resp.statusCode(), null);
        if (resp.statusCode() >= 400) {
            throw new IOException("Servidor MCP recusou a resposta a " + method + " (" + resp.statusCode() + ")" + errorDetail(resp.body()));
        }
    }

    /** Trecho do corpo do erro para a mensagem (sem quebras; o que parece token é cortado). */
    static String bodyHint(String body) {
        if (body == null || body.isBlank()) return "";
        String t = body.replaceAll("\\s+", " ").trim()
                .replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+", "$1***")
                .replaceAll("(?i)(access_token|refresh_token|client_secret|api[_-]?key)(\"?\\s*[:=]\\s*\"?)[^\"&\\s,}]+", "$1$2***");
        return ": " + (t.length() <= 500 ? t : t.substring(0, 499) + "…");
    }

    private void notify(String method) throws IOException {
        String sent = MiniJson.stringify(Map.of("jsonrpc", "2.0", "method", method));
        traceMessage("enviado", sent, null, null);
        HttpResponse<String> resp = send(sent, HttpResponse.BodyHandlers.ofString(), method, null);
        traceMessage("recebido", resp.body(), resp.statusCode(), null);
        if (resp.statusCode() >= 400) {
            throw new IOException("Servidor MCP recusou " + method + " (" + resp.statusCode() + ")" + bodyHint(resp.body()));
        }
    }

    private HttpResponse<String> post(String json) throws IOException {
        return send(json, HttpResponse.BodyHandlers.ofString());
    }

    private <T> HttpResponse<T> send(String json, HttpResponse.BodyHandler<T> handler) throws IOException {
        return send(json, handler, null, null);
    }

    private <T> HttpResponse<T> send(String json, HttpResponse.BodyHandler<T> handler, String mcpMethod, String mcpName)
            throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", protocolVersion)
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null && !stateless) b.header("Mcp-Session-Id", sessionId);
        if (mcpMethod != null && !"initialize".equals(mcpMethod)) b.header("Mcp-Method", mcpMethod);
        if (mcpName != null && !mcpName.isBlank()) b.header("Mcp-Name", mcpName);
        headers.forEach(b::header);
        try {
            return http.send(b.build(), handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Chamada ao MCP interrompida");
        }
    }

    /** Lê o corpo SSE e devolve a mensagem JSON-RPC com o id esperado. */
    static Map<String, Object> fromSse(String body, long id) throws IOException {
        StringBuilder data = new StringBuilder();
        for (String line : (body + "\n\n").split("\\R", -1)) {
            if (line.startsWith("data:")) {
                data.append(line.substring(5).stripLeading()).append('\n');
            } else if (line.isEmpty() && data.length() > 0) {
                try {
                    Map<String, Object> m = MiniJson.parseObject(data.toString().trim());
                    Object mid = m.get("id");
                    if (mid instanceof Number n && n.longValue() == id) return m;
                } catch (IllegalArgumentException ignored) {
                    // evento que não é JSON-RPC: ignora
                }
                data.setLength(0);
            }
        }
        throw new IOException("Resposta SSE do MCP sem a mensagem esperada");
    }
}
