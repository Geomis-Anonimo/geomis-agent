package com.geomis.tools;

import java.io.IOException;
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
    public static final String PROTOCOL_VERSION = "2025-06-18";
    static final int MAX_RESPONSE_CHARS = 2_000_000;

    public record RemoteTool(String name, String description, Map<String, Object> inputSchema,
                             Boolean readOnlyHint, Boolean destructiveHint) {}

    public record CallResult(String text, boolean isError) {}

    private final URI uri;
    private final Map<String, String> headers;
    private final HttpClient http;
    private final Duration timeout;
    private final AtomicLong ids = new AtomicLong(1);
    private String sessionId;

    public McpClient(URI uri, Map<String, String> headers, Duration timeout) {
        this.uri = uri;
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public void initialize() throws IOException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "geomis-agent", "version", "0.1"));
        request("initialize", params);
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
        Map<String, Object> res = request("tools/call", Map.of("name", name, "arguments", args == null ? Map.of() : args));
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
        return new CallResult(sb.toString().trim(), Boolean.TRUE.equals(res.get("isError")));
    }

    // ---------- transporte ----------

    private Map<String, Object> request(String method, Map<String, Object> params) throws IOException {
        long id = ids.getAndIncrement();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("jsonrpc", "2.0");
        msg.put("id", id);
        msg.put("method", method);
        msg.put("params", params);
        HttpResponse<String> resp = post(MiniJson.stringify(msg));

        String sid = resp.headers().firstValue("Mcp-Session-Id").orElse(null);
        if (sid != null) sessionId = sid;

        if (resp.statusCode() == 401 || resp.statusCode() == 403) {
            throw new IOException("Não autorizado pelo servidor MCP (" + resp.statusCode() + ")");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("Servidor MCP respondeu " + resp.statusCode() + " (" + method + ")" + bodyHint(resp.body()));
        }
        String body = resp.body();
        if (body.length() > MAX_RESPONSE_CHARS) throw new IOException("Resposta do MCP grande demais");

        String type = resp.headers().firstValue("Content-Type").orElse("");
        Map<String, Object> rpc = type.contains("text/event-stream") ? fromSse(body, id) : MiniJson.parseObject(body);
        if (rpc.get("error") instanceof Map<?, ?> err) {
            throw new IOException("Erro do MCP: " + err.get("message"));
        }
        if (!(rpc.get("result") instanceof Map<?, ?> result)) throw new IOException("Resposta do MCP sem resultado");
        @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) result;
        return r;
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
        HttpResponse<String> resp = post(MiniJson.stringify(Map.of("jsonrpc", "2.0", "method", method)));
        if (resp.statusCode() >= 400) {
            throw new IOException("Servidor MCP recusou " + method + " (" + resp.statusCode() + ")" + bodyHint(resp.body()));
        }
    }

    private HttpResponse<String> post(String json) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", PROTOCOL_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) b.header("Mcp-Session-Id", sessionId);
        headers.forEach(b::header);
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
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
