package com.geomis.tools;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Servidor MCP stateless: _meta em toda requisição, input_required → inputResponses, -32021/-32020. */
class McpStatelessTest {
    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<Map<String, String>> hdrs = new CopyOnWriteArrayList<>();
    private volatile int inputRounds = 1;   // quantas vezes responde input_required
    private volatile boolean demand32021 = false; // exige confirmação (-32021) até ver a versão stateless
    private volatile boolean mismatch = false;
    private volatile boolean statelessInfo = true; // initialize devolve serverInfo StatelessServer
    private volatile boolean demand32022 = false;  // recusa qualquer versão ≠ 2026-07-28 com -32022

    @org.junit.jupiter.api.BeforeEach
    void reset() { McpClient.forgetStatelessServers(); }

    @AfterEach
    void stop() { if (server != null) server.stop(0); }

    private void reply(com.sun.net.httpserver.HttpExchange ex, int status, String json) throws java.io.IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
    }

    private McpClient start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(body);
            hdrs.add(Map.of("method", String.valueOf(ex.getRequestHeaders().getFirst("Mcp-Method")),
                    "name", String.valueOf(ex.getRequestHeaders().getFirst("Mcp-Name")),
                    "ver", String.valueOf(ex.getRequestHeaders().getFirst("MCP-Protocol-Version"))));
            Map<String, Object> m = MiniJson.parseObject(body);
            Object id = m.get("id");
            String method = String.valueOf(m.get("method"));
            if ("initialize".equals(method)) {
                reply(ex, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"serverInfo\":{\"name\":\"" + (statelessInfo ? "StatelessServer" : "Legado") + "\"}}}");
            } else if (demand32022 && method.startsWith("tools/") && !"2026-07-28".equals(ex.getRequestHeaders().getFirst("MCP-Protocol-Version"))) {
                reply(ex, 400, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32022,\"message\":\"Unsupported protocol version\","
                        + "\"data\":{\"requested\":\"2025-11-25\",\"supported\":[\"2025-11-25\",\"2025-03-26\",\"2026-07-28\",\"2024-11-05\"]}}}");
            } else if ("tools/call".equals(method)) {
                Map<?, ?> p = (Map<?, ?>) m.get("params");
                Map<?, ?> meta = (Map<?, ?>) p.get("_meta");
                if (mismatch) {
                    reply(ex, 400, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32020,\"message\":\"header mismatch\"}}");
                } else if (demand32021 && !McpClient.STATELESS_PROTOCOL_VERSION.equals(meta.get("io.modelcontextprotocol/protocolVersion"))) {
                    reply(ex, 400, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32021,\"message\":\"requires user confirmation\"}}");
                } else {
                    long done = bodies.stream().filter(b -> b.contains("\"inputResponses\"")).count();
                    if (p.get("inputResponses") == null && inputRounds > 0 || p.get("inputResponses") != null && done < inputRounds) {
                        reply(ex, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"resultType\":\"input_required\","
                                + "\"inputRequests\":{\"k1\":{\"method\":\"elicitation/create\",\"params\":{\"mode\":\"form\","
                                + "\"message\":\"Excluir?\",\"requestedSchema\":{\"type\":\"object\",\"properties\":{\"confirm\":{\"type\":\"boolean\"}},\"required\":[\"confirm\"]}}}},"
                                + "\"requestState\":\"estado-opaco\"}}");
                    } else {
                        reply(ex, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"excluido\"}]}}");
                    }
                }
            } else {
                reply(ex, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"tools\":[]}}");
            }
            ex.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        return new McpClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), Map.of(), Duration.ofSeconds(10));
    }

    private Map<String, Object> last(String method) {
        Map<String, Object> found = null;
        for (String b : bodies) {
            Map<String, Object> m = MiniJson.parseObject(b);
            if (method.equals(m.get("method"))) found = m;
        }
        assertNotNull(found, "sem " + method);
        return found;
    }

    @Test
    void metaEHeadersEmToolsListEToolsCall() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(1L));
        inputRounds = 0;
        c.initialize();
        assertTrue(c.isStateless());
        c.listTools();
        c.callTool("delete_event", Map.of("id", "x"));
        assertEquals(0, bodies.stream().filter(b -> b.contains("notifications/initialized")).count());
        for (String method : List.of("tools/list", "tools/call")) {
            Map<?, ?> meta = (Map<?, ?>) ((Map<?, ?>) last(method).get("params")).get("_meta");
            assertEquals(McpClient.STATELESS_PROTOCOL_VERSION, meta.get("io.modelcontextprotocol/protocolVersion"));
            assertEquals(Map.of("name", "geomis-agent", "version", "0.1"), meta.get("io.modelcontextprotocol/clientInfo"));
            assertEquals(Map.of("elicitation", Map.of("form", Map.of())), meta.get("io.modelcontextprotocol/clientCapabilities"));
        }
        Map<String, String> h = hdrs.get(hdrs.size() - 1);
        assertEquals("tools/call", h.get("method"));
        assertEquals("delete_event", h.get("name"));
        assertEquals(McpClient.STATELESS_PROTOCOL_VERSION, h.get("ver"));
    }

    @Test
    void modoLegadoNaoEnviaMetaDeProtocolo() throws Exception {
        McpClient c = start();
        statelessInfo = false;
        inputRounds = 0;
        c.initialize();
        assertFalse(c.isStateless());
        c.listTools();
        c.callTool("x", Map.of());
        for (String b : bodies) assertFalse(b.contains("io.modelcontextprotocol/"), b);
        assertEquals(McpClient.PROTOCOL_VERSION, hdrs.get(hdrs.size() - 1).get("ver"));
        assertEquals(1, bodies.stream().filter(b -> b.contains("notifications/initialized")).count());
    }

    @Test
    void erro32022ComSupportedRepeteEm20260728() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(1L));
        statelessInfo = false;
        demand32022 = true;
        inputRounds = 0;
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertEquals("excluido", r.text());
        assertTrue(c.isStateless());
        Map<?, ?> meta = (Map<?, ?>) ((Map<?, ?>) last("tools/call").get("params")).get("_meta");
        assertEquals("2026-07-28", meta.get("io.modelcontextprotocol/protocolVersion"));
        assertEquals("2026-07-28", hdrs.get(hdrs.size() - 1).get("ver"));
        assertEquals(2, bodies.stream().filter(b -> b.contains("\"tools/call\"")).count()); // uma tentativa + um retry
    }

    @Test
    void inputRequiredAceitaEReenviaComEstado() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(9L));
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of("id", "x"));
        assertFalse(r.isError());
        assertEquals("excluido", r.text());
        Map<?, ?> p = (Map<?, ?>) last("tools/call").get("params");
        assertEquals("estado-opaco", p.get("requestState"));
        Map<?, ?> resp = (Map<?, ?>) ((Map<?, ?>) p.get("inputResponses")).get("k1");
        assertEquals("accept", resp.get("action"));
        assertEquals(Map.of("confirm", true), resp.get("content"));
        assertEquals("delete_event", p.get("name"));
        assertEquals(1, r.log().size());
    }

    @Test
    void semAprovacaoViraPedidoDeAprovacao() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.unapproved());
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of("id", "x"));
        assertTrue(r.isError());
        assertEquals("Excluir?", r.pendingApproval());
        assertEquals(1, bodies.stream().filter(b -> b.contains("\"tools/call\"")).count());
    }

    @Test
    void campoObrigatorioSemDefaultCancela() {
        McpClient.ElicitationDecision d = McpElicitation.fill(Map.of("type", "object",
                "properties", Map.of("motivo", Map.of("type", "string")), "required", List.of("motivo")));
        assertEquals("cancel", d.action());
        assertTrue(d.note().startsWith("ambíguo:"));
    }

    @Test
    void duasRodadasSeguidasResolvem() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(1L));
        inputRounds = 2;
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertFalse(r.isError());
        assertEquals("excluido", r.text());
        assertEquals(2, r.log().size());
    }

    @Test
    void limiteDeRodadas() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(1L));
        inputRounds = 10;
        c.initialize();
        IOExceptionHolder.assertThrows(() -> c.callTool("delete_event", Map.of()), "mais de 3");
        assertEquals(4, bodies.stream().filter(b -> b.contains("\"tools/call\"")).count());
    }

    @Test
    void fallback32021UsaVersaoStateless() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(1L));
        demand32021 = true;
        inputRounds = 0;
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertEquals("excluido", r.text());
        Map<?, ?> meta = (Map<?, ?>) ((Map<?, ?>) last("tools/call").get("params")).get("_meta");
        assertEquals(McpClient.STATELESS_PROTOCOL_VERSION, meta.get("io.modelcontextprotocol/protocolVersion"));
        assertEquals(McpClient.STATELESS_PROTOCOL_VERSION, hdrs.get(hdrs.size() - 1).get("ver"));
    }

    @Test
    void erro32020EhTratadoComMensagemClara() throws Exception {
        McpClient c = start();
        mismatch = true;
        c.initialize();
        McpClient.McpRpcException e = assertThrows(McpClient.McpRpcException.class, () -> c.callTool("x", Map.of()));
        assertEquals(-32020L, e.code());
        assertTrue(e.getMessage().contains("-32020"));
    }

    private interface Thrower { void run() throws Exception; }
    private static final class IOExceptionHolder {
        static void assertThrows(Thrower t, String part) {
            try { t.run(); fail("esperava erro"); }
            catch (java.io.IOException e) { assertTrue(e.getMessage().contains(part), e.getMessage()); }
            catch (Exception e) { fail(e); }
        }
    }
}
