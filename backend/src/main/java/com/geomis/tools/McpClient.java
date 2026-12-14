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
    static final int MAX_RESPONSE_CHARS = 2_000_000;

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
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of("elicitation", Map.of("form", Map.of())));
        params.put("clientInfo", Map.of("name", "geomis-agent", "version", "0.1"));
        Map<String, Object> result = request("initialize", params);
        // Versão negociada: vai no cabeçalho MCP-Protocol-Version de todas as requisições seguintes.
        if (result.get("protocolVersion") instanceof String v && !v.isBlank() && v.length() <= 20) protocolVersion = v;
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
            res = request("tools/call", Map.of("name", name, "arguments", args == null ? Map.of() : args));
        } catch (IOException e) {
            if (unresolved != null || pendingApproval != null) {
                return new CallResult(unresolved != null ? unresolved : "O servidor pediu confirmação: " + pendingApproval,
                        true, List.copyOf(elicitationLog), pendingApproval);
            }
            throw e;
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

    // ---------- transporte ----------

    private Map<String, Object> request(String method, Map<String, Object> params) throws IOException {
        long id = ids.getAndIncrement();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("jsonrpc", "2.0");
        msg.put("id", id);
        msg.put("method", method);
        msg.put("params", params);
        String sent = MiniJson.stringify(msg);
        traceMessage("enviado", sent, null, null);
        HttpResponse<InputStream> resp = postStream(sent);

        String sid = resp.headers().firstValue("Mcp-Session-Id").orElse(null);
        if (sid != null) sessionId = sid;
        traceStatus = resp.statusCode();

        if (resp.statusCode() == 401 || resp.statusCode() == 403) {
            closeQuietly(resp.body());
            traceMessage("recebido", "", resp.statusCode(), sid);
            throw new IOException("Não autorizado pelo servidor MCP (" + resp.statusCode() + ")");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            String errBody = readLimited(resp.body());
            traceMessage("recebido", errBody, resp.statusCode(), sid);
            throw new IOException("Servidor MCP respondeu " + resp.statusCode() + " (" + method + ")" + errorDetail(errBody));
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
            throw new IOException(rpcError(err));
        }
        if (!(rpc.get("result") instanceof Map<?, ?> result)) throw new IOException("Resposta do MCP sem resultado");
        @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) result;
        return r;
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
            String message = p.get("message") instanceof String s ? s : "";
            Map<String, Object> schema = p.get("requestedSchema") instanceof Map<?, ?> sm ? (Map<String, Object>) sm : Map.of();
            ElicitationDecision d = elicitationHandler == null
                    ? new ElicitationDecision("cancel", null, "sem tratador de confirmação")
                    : elicitationHandler.handle(message, schema);
            String action = d.action();
            elicitationLog.add(OffsetDateTime.now() + " elicitation recebida: \""
                    + bodyHintText(message) + "\" → respondida: " + action + (d.note() == null ? "" : " (" + d.note() + ")"));
            if (!"accept".equals(action)) {
                if (d.note() != null && d.note().startsWith("campos:")) {
                    unresolved = "o servidor pediu: " + message + " — " + d.note();
                } else if (d.note() != null && d.note().startsWith("sem aprovação")) {
                    pendingApproval = message;
                }
            }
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
        HttpResponse<String> resp = post(sent);
        traceMessage("recebido", resp.body(), resp.statusCode(), null);
        if (resp.statusCode() >= 400) {
            throw new IOException("Servidor MCP recusou " + method + " (" + resp.statusCode() + ")" + bodyHint(resp.body()));
        }
    }

    private HttpResponse<String> post(String json) throws IOException {
        return send(json, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<InputStream> postStream(String json) throws IOException {
        return send(json, HttpResponse.BodyHandlers.ofInputStream());
    }

    private <T> HttpResponse<T> send(String json, HttpResponse.BodyHandler<T> handler) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", protocolVersion)
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) b.header("Mcp-Session-Id", sessionId);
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
