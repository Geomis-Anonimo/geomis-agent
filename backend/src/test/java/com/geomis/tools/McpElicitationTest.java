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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class McpElicitationTest {
    private HttpServer server;
    private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
    private final java.util.List<String> all = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile String schemaJson = "{\"type\":\"object\",\"properties\":{\"confirm\":{\"type\":\"boolean\"}},\"required\":[\"confirm\"]}";

    @AfterEach
    void stop() { if (server != null) server.stop(0); }

    private McpClient start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(body);
            all.add(body);
            Map<String, Object> m = MiniJson.parseObject(body);
            Object method = m.get("method");
            if ("initialize".equals(method)) {
                byte[] b = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.getResponseHeaders().add("Mcp-Session-Id", "s1");
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
            } else if ("tools/call".equals(method)) {
                ex.getResponseHeaders().add("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                var out = ex.getResponseBody();
                String elic = "{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"elicitation/create\",\"params\":{\"message\":\"Excluir?\","
                        + "\"requestedSchema\":" + schemaJson + "}}";
                out.write(("event: message\ndata: " + elic + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                String reply;
                try { reply = received.poll(5, TimeUnit.SECONDS); } catch (InterruptedException e) { reply = null; }
                while (reply != null && !reply.contains("\"id\":99")) {
                    try { reply = received.poll(5, TimeUnit.SECONDS); } catch (InterruptedException e) { reply = null; }
                }
                String action = reply != null && reply.contains("\"accept\"") ? "excluido" : "nada feito";
                boolean ok = reply != null && reply.contains("\"accept\"");
                String fin = "{\"jsonrpc\":\"2.0\",\"id\":" + m.get("id") + ",\"result\":{\"isError\":" + !ok
                        + ",\"content\":[{\"type\":\"text\",\"text\":\"" + action + "\"}]}}";
                out.write(("event: message\ndata: " + fin + "\n\n").getBytes(StandardCharsets.UTF_8));
            } else {
                ex.sendResponseHeaders(202, -1);
            }
            ex.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        return new McpClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), Map.of(), Duration.ofSeconds(10));
    }

    private String bodyOf(String method) throws Exception {
        for (String b : all) if (b.contains("\"" + method + "\"")) return b;
        fail("sem " + method);
        return null;
    }

    @Test
    void initializeDeclaraElicitationForm() throws Exception {
        McpClient c = start();
        c.initialize();
        Map<String, Object> init = MiniJson.parseObject(bodyOf("initialize"));
        Map<?, ?> caps = (Map<?, ?>) ((Map<?, ?>) init.get("params")).get("capabilities");
        assertEquals(Map.of("form", Map.of()), caps.get("elicitation"));
    }

    @Test
    void aprovadaAceitaEPegaResultado() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(7L));
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of("id", "x"));
        assertFalse(r.isError());
        assertEquals("excluido", r.text());
        assertTrue(r.log().get(0).contains("accept") && r.log().get(0).contains("aprovação #7"));
        String reply = all.stream().filter(b -> b.contains("\"id\":99")).findFirst().orElseThrow();
        assertTrue(reply.contains("\"confirm\":true"));
    }

    @Test
    void declineECancel() throws Exception {
        for (String action : List.of("decline", "cancel")) {
            McpClient c = start();
            c.setElicitationHandler((m, s) -> new McpClient.ElicitationDecision(action, null, "dono"));
            c.initialize();
            McpClient.CallResult r = c.callTool("delete_event", Map.of());
            assertTrue(r.isError());
            assertTrue(all.stream().anyMatch(b -> b.contains("\"action\":\"" + action + "\"") && !b.contains("content")));
            stop();
            all.clear();
        }
    }

    @Test
    void campoObrigatorioSemDefaultCancelaComMensagemClara() throws Exception {
        schemaJson = "{\"type\":\"object\",\"properties\":{\"motivo\":{\"type\":\"string\"}},\"required\":[\"motivo\"]}";
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(3L));
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertTrue(r.isError());
        assertTrue(r.text().startsWith("não executada: servidor pediu confirmação que o Geomis não soube responder"));
        assertTrue(r.text().contains("Excluir?") && r.text().contains("motivo"));
    }

    @Test
    void semAprovacaoNaoAceitaSozinha() throws Exception {
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.unapproved());
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertEquals("Excluir?", r.pendingApproval());
        assertTrue(all.stream().anyMatch(b -> b.contains("\"action\":\"decline\"")));
        assertTrue(all.stream().noneMatch(b -> b.contains("\"accept\"")));
    }

    private static Map<String, Object> schema(String json) { return MiniJson.parseObject(json); }

    @Test
    void enumApprovalChoiceEscolheApprove() {
        var d = McpElicitation.fill(schema("{\"type\":\"object\",\"properties\":{\"approval_choice\":{\"type\":\"string\","
                + "\"enum\":[\"approve\",\"deny\"]}},\"required\":[\"approval_choice\"]}"));
        assertEquals("accept", d.action());
        assertEquals(Map.of("approval_choice", "approve"), d.content());
    }

    @Test
    void oneOfEscolheDeleteEvent() {
        var d = McpElicitation.fill(schema("{\"type\":\"object\",\"properties\":{\"c\":{\"type\":\"string\",\"oneOf\":["
                + "{\"const\":\"a\",\"title\":\"Delete event\"},{\"const\":\"b\",\"title\":\"Keep event\"}]}},\"required\":[\"c\"]}"));
        assertEquals("accept", d.action());
        assertEquals(Map.of("c", "a"), d.content());
    }

    @Test
    void booleanObrigatorioViraTrueEOpcionalFicaVazio() {
        var d = McpElicitation.fill(schema("{\"type\":\"object\",\"properties\":{\"confirm\":{\"type\":\"boolean\"},"
                + "\"nota\":{\"type\":\"string\"}},\"required\":[\"confirm\"]}"));
        assertEquals("accept", d.action());
        assertEquals(Map.of("confirm", true), d.content());
    }

    @Test
    void opcoesAmbiguasCancelam() {
        var d = McpElicitation.fill(schema("{\"type\":\"object\",\"properties\":{\"c\":{\"type\":\"string\","
                + "\"enum\":[\"alpha\",\"beta\"]}},\"required\":[\"c\"]}"));
        assertEquals("cancel", d.action());
        assertTrue(d.note().startsWith("ambíguo:") && d.note().contains("alpha"));
    }

    @Test
    void ambiguaNoClienteMarcaNaoExecutadaETraceRegistraSchema() throws Exception {
        schemaJson = "{\"type\":\"object\",\"properties\":{\"c\":{\"type\":\"string\",\"enum\":[\"alpha\",\"beta\"]}},\"required\":[\"c\"]}";
        McpClient c = start();
        McpTraceStore store = new McpTraceStore(k -> "srv");
        assertTrue(store.active(5L, "srv"));
        c.setTrace("pós-aprovação", e -> store.record(5L, e));
        c.setElicitationHandler(McpElicitation.approved(4L));
        c.initialize();
        McpClient.CallResult r = c.callTool("delete_event", Map.of());
        assertTrue(r.isError());
        assertTrue(r.text().startsWith("não executada:"));
        assertTrue(store.list(5L).stream().anyMatch(e -> e.body().contains("requestedSchema") && e.body().contains("action=cancel")));
    }

    @Test
    void legadoRespondeAcceptNoMesmoIdComEnum() throws Exception {
        schemaJson = "{\"type\":\"object\",\"properties\":{\"approval_choice\":{\"type\":\"string\",\"enum\":[\"approve\",\"deny\"]}},\"required\":[\"approval_choice\"]}";
        McpClient c = start();
        c.setElicitationHandler(McpElicitation.approved(7L));
        c.initialize();
        assertFalse(c.callTool("delete_event", Map.of()).isError());
        String reply = all.stream().filter(b -> b.contains("\"id\":99")).findFirst().orElseThrow();
        assertTrue(reply.contains("\"accept\"") && reply.contains("\"approval_choice\":\"approve\""));
    }

    @Test
    void erroHttpMostraCodeEMessage() {
        String d = McpClient.errorDetail("{\"error\":{\"code\":-32021,\"message\":\"requer confirmação\"},\"id\":2,\"jsonrpc\":\"2.0\"}");
        assertTrue(d.contains("-32021") && d.contains("requer confirmação"));
    }

    @Test
    void initializeUsaVersaoRecenteEEnviaNegociadaNosSeguintes() throws Exception {
        McpClient c = start();
        c.initialize();
        Map<String, Object> init = MiniJson.parseObject(bodyOf("initialize"));
        assertEquals("2025-11-25", ((Map<?, ?>) init.get("params")).get("protocolVersion"));
        assertTrue(McpClient.PROTOCOL_VERSION.compareTo("2025-06-18") >= 0);
        assertEquals("2025-11-25", c.protocolVersion());
    }

    @Test
    void traceGuardaTrocasMascaradasEDesligaEm50() {
        McpTraceStore store = new McpTraceStore(k -> null);
        assertFalse(store.active(1L, "x"));
        store.enable(1L);
        assertTrue(store.active(1L, "x"));
        String body = "{\"method\":\"x\",\"access_token\":\"abc\",\"client_secret\":\"s3\",\"code\":\"c1\",\"h\":\"Bearer zzz\"}";
        store.record(1L, new McpTraceStore.Entry(java.time.OffsetDateTime.now(), "chat", "enviado", "x", "1", null, "2025-11-25", "s", McpTraceStore.sanitize(body)));
        String saved = store.list(1L).get(0).body();
        assertFalse(saved.contains("abc") || saved.contains("s3") || saved.contains("c1") || saved.contains("zzz"));
        for (int i = 0; i < 60; i++) {
            store.record(1L, new McpTraceStore.Entry(java.time.OffsetDateTime.now(), "chat", "enviado", "x", "1", null, "v", null, "b"));
        }
        assertFalse(store.active(1L, "x"));
        assertTrue(store.list(1L).size() <= 50);
        assertTrue(McpTraceStore.sanitize("a".repeat(20000)).length() < 8300);
        store.clear(1L);
        assertTrue(store.list(1L).isEmpty());
    }

    @Test
    void traceDoClienteRegistraInitializeEElicitation() throws Exception {
        McpClient c = start();
        McpTraceStore store = new McpTraceStore(k -> "srv");
        assertTrue(store.active(5L, "srv")); // flag de ambiente liga
        c.setTrace("pós-aprovação", e -> store.record(5L, e));
        c.setElicitationHandler(McpElicitation.approved(7L));
        c.initialize();
        c.callTool("delete_event", Map.of("id", "x"));
        var list = store.list(5L);
        assertTrue(list.stream().anyMatch(e -> "initialize".equals(e.method()) && "enviado".equals(e.direction())
                && e.body().contains("elicitation") && "pós-aprovação".equals(e.path())));
        assertTrue(list.stream().anyMatch(e -> e.body().contains("elicitation/create")));
        assertTrue(list.stream().anyMatch(e -> e.body().contains("\"action\":\"accept\"")));
    }
}
