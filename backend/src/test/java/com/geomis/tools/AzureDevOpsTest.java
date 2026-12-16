package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** Azure DevOps com a API simulada (sem rede). REGRAS.md 12.8. */
class AzureDevOpsTest {
    static final String PAT = "pat-super-secreto-123";
    static final String ORG = "https://dev.azure.com/acme";

    record Call(String method, URI uri, Map<String, String> headers, String body) {
        String path() { return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()); }
    }

    static class Fake implements AzureDevOpsApi.Transport {
        final List<Call> calls = new CopyOnWriteArrayList<>();
        final Function<Call, AzureDevOpsApi.Resp> handler;
        final AtomicInteger running = new AtomicInteger(), maxRunning = new AtomicInteger();
        long delayMs = 0;

        Fake(Function<Call, AzureDevOpsApi.Resp> handler) { this.handler = handler; }

        @Override
        public AzureDevOpsApi.Resp send(String method, URI uri, Map<String, String> headers, String body) throws IOException {
            Call c = new Call(method, uri, headers, body);
            calls.add(c);
            int n = running.incrementAndGet();
            maxRunning.accumulateAndGet(n, Math::max);
            try {
                if (delayMs > 0) Thread.sleep(delayMs);
                return handler.apply(c);
            } catch (InterruptedException e) {
                throw new IOException(e);
            } finally {
                running.decrementAndGet();
            }
        }
    }

    @BeforeEach
    void limparCache() { AzureDevOps.clearCache(); }

    static AzureDevOpsApi.Resp ok(String json) { return new AzureDevOpsApi.Resp(200, json, Map.of("content-type", "application/json")); }
    static AzureDevOpsApi.Resp status(int s, String json) { return new AzureDevOpsApi.Resp(s, json, Map.of("content-type", "application/json")); }

    static AzureDevOps ado(Fake f, String defaultProject) {
        return new AzureDevOps(new AzureDevOpsApi(ORG, PAT, f, ms -> { }), defaultProject);
    }

    static Map<String, Object> json(McpClient.CallResult r) {
        return MiniJson.parseObject(r.text());
    }

    @Test
    void catalogoTemSoLeituraELiberaEscritaComAprovacao() {
        List<McpClient.RemoteTool> tools = AzureDevOps.tools();
        List<String> names = tools.stream().map(McpClient.RemoteTool::name).toList();
        for (String n : List.of("listar_projetos", "listar_work_items", "ver_work_item", "criar_work_item", "atualizar_work_item",
                "comentar_work_item", "listar_iteracoes", "listar_repositorios", "listar_branches", "listar_commits",
                "listar_pull_requests", "ver_pull_request", "listar_pipelines", "listar_execucoes", "ultimo_build",
                "resumo_ultimos_builds", "ver_build", "campos_work_item", "tipos_work_item", "criar_work_items_lote")) {
            assertTrue(names.contains(n), n);
        }
        assertEquals(20, names.size());
        for (McpClient.RemoteTool t : tools) {
            String perm = ToolPolicy.defaultPermission(t.name(), t.readOnlyHint(), t.destructiveHint());
            boolean escrita = List.of("criar_work_item", "atualizar_work_item", "comentar_work_item", "criar_work_items_lote").contains(t.name());
            assertEquals(escrita ? ToolPolicy.ASK : ToolPolicy.ALLOW, perm, t.name());
            assertTrue(ToolPolicy.toolKey(McpServerService.AZURE_SLUG, t.name()).length() < ToolPolicy.MAX_KEY, t.name());
            assertFalse(t.name().matches(".*(excluir|apagar|delete|remover|disparar|merge|push|aprovar).*"), t.name());
            assertEquals("object", t.inputSchema().get("type"));
        }
        assertEquals("azure_devops__resumo_ultimos_builds", ToolPolicy.toolKey(McpServerService.AZURE_SLUG, "resumo_ultimos_builds"));
    }

    @Test
    void organizacaoSoDaNuvem() {
        assertEquals(ORG, AzureDevOpsApi.normalizeOrg(" https://dev.azure.com/acme/ "));
        for (String ruim : List.of("http://dev.azure.com/acme", "https://dev.azure.com/", "https://evil.com/acme",
                "https://dev.azure.com.evil.com/acme", "https://dev.azure.com/acme/projeto", "https://u:p@dev.azure.com/acme", "")) {
            assertThrows(BusinessException.class, () -> AzureDevOpsApi.normalizeOrg(ruim), ruim);
        }
        assertThrows(BusinessException.class, () -> AzureDevOpsApi.validPat("com espaco"));
        assertThrows(BusinessException.class, () -> AzureDevOpsApi.validPat(" "));
    }

    @Test
    void patVaiSoNoCabecalhoBasicENuncaNaMensagemDeErro() throws Exception {
        Fake f = new Fake(c -> status(400, "{\"message\":\"erro com " + PAT + " dentro\"}"));
        BusinessException e = assertThrows(BusinessException.class, () -> ado(f, "P").call("listar_projetos", Map.of()));
        assertFalse(e.getMessage().contains(PAT));
        Call c = f.calls.get(0);
        assertEquals("Basic " + Base64.getEncoder().encodeToString((":" + PAT).getBytes()), c.headers().get("Authorization"));
        assertFalse(c.path().contains(PAT));
        assertTrue(c.uri().toString().startsWith(ORG + "/_apis/projects"));
    }

    @Test
    void erro401e403DizemOEscopoQueFalta() {
        Fake f401 = new Fake(c -> status(401, "{}"));
        BusinessException e = assertThrows(BusinessException.class, () -> ado(f401, "P").call("listar_commits", Map.of("repositorio", "r")));
        assertTrue(e.getMessage().contains("Code (Read)") && e.getMessage().contains("expirado"), e.getMessage());

        Fake f403 = new Fake(c -> status(403, "{}"));
        e = assertThrows(BusinessException.class, () -> ado(f403, "P").call("criar_work_item", Map.of("tipo", "Bug", "titulo", "x")));
        assertTrue(e.getMessage().contains("Work Items (Read & Write)"), e.getMessage());
        e = assertThrows(BusinessException.class, () -> ado(f403, "P").call("ver_build", Map.of("id", 1)));
        assertTrue(e.getMessage().contains("Build (Read)"), e.getMessage());
        e = assertThrows(BusinessException.class, () -> ado(f403, "P").call("listar_projetos", Map.of()));
        assertTrue(e.getMessage().contains("Project and Team (Read)"), e.getMessage());

        // PAT inválido: o Azure DevOps responde 203 com a página de login
        Fake f203 = new Fake(c -> new AzureDevOpsApi.Resp(203, "<html>login</html>", Map.of("content-type", "text/html")));
        e = assertThrows(BusinessException.class, () -> ado(f203, "P").call("listar_projetos", Map.of()));
        assertTrue(e.getMessage().contains("recusou o PAT"));
    }

    @Test
    void limiteDeRequisicoes429EsperaRetryAfterEDepoisDesiste() throws Exception {
        AtomicInteger n = new AtomicInteger();
        Fake f = new Fake(c -> n.incrementAndGet() < 3
                ? new AzureDevOpsApi.Resp(429, "{}", Map.of("retry-after", "7"))
                : ok("{\"value\":[{\"name\":\"Alfa\"}]}"));
        List<Long> esperas = new ArrayList<>();
        AzureDevOps a = new AzureDevOps(new AzureDevOpsApi(ORG, PAT, f, esperas::add), null);
        Map<String, Object> r = json(a.call("listar_projetos", Map.of()));
        assertEquals(1L, r.get("total_nesta_pagina"));
        assertEquals(List.of(7000L, 7000L), esperas);

        Fake sempre = new Fake(c -> new AzureDevOpsApi.Resp(429, "{}", Map.of("retry-after", "3")));
        BusinessException e = assertThrows(BusinessException.class,
                () -> new AzureDevOps(new AzureDevOpsApi(ORG, PAT, sempre, ms -> { }), null).call("listar_projetos", Map.of()));
        assertTrue(e.getMessage().contains("limitou"));
        assertEquals(AzureDevOpsApi.MAX_ATTEMPTS, sempre.calls.size());

        Fake longo = new Fake(c -> new AzureDevOpsApi.Resp(429, "{}", Map.of("retry-after", "600")));
        assertThrows(BusinessException.class, () -> ado(longo, null).call("listar_projetos", Map.of()));
        assertEquals(1, longo.calls.size()); // espera longa demais: não segura a conversa
    }

    @Test
    void listarWorkItemsMontaWiqlComEuEscapaAspasEPagina() throws Exception {
        Fake f = new Fake(c -> {
            if (c.path().contains("/wiql")) return ok("{\"workItems\":[{\"id\":10},{\"id\":11},{\"id\":12}]}");
            return ok("{\"value\":[{\"id\":12,\"fields\":{\"System.WorkItemType\":\"Bug\",\"System.Title\":\"C\",\"System.State\":\"Active\","
                    + "\"System.TeamProject\":\"Loja Online\",\"System.AssignedTo\":{\"displayName\":\"Ana\",\"uniqueName\":\"ana@x.com\"}}}]}");
        });
        Map<String, Object> r = json(ado(f, "Loja Online").call("listar_work_items",
                Map.of("responsavel", "eu", "tipo", "Bug", "texto", "d'agua", "estado", "Active", "limite", 1, "pular", 2)));
        Call wiql = f.calls.get(0);
        assertEquals("POST", wiql.method());
        assertTrue(wiql.path().startsWith("/acme/Loja%20Online/_apis/wit/wiql?$top=3"), wiql.path());
        String q = (String) MiniJson.parseObject(wiql.body()).get("query");
        assertTrue(q.contains("[System.AssignedTo] = @Me") && q.contains("[System.TeamProject] = 'Loja Online'")
                && q.contains("CONTAINS 'd''agua'") && q.contains("[System.WorkItemType] = 'Bug'"), q);
        List<?> itens = (List<?>) r.get("itens");
        assertEquals(1, itens.size());
        Map<?, ?> wi = (Map<?, ?>) itens.get(0);
        assertEquals(12L, wi.get("id"));
        assertEquals(ORG + "/Loja%20Online/_workitems/edit/12", wi.get("link"));
        assertTrue(String.valueOf(wi.get("responsavel")).contains("Ana"));
        assertEquals(Boolean.TRUE, r.get("tem_mais"));
        assertEquals(3L, r.get("proximo_pular"));
        // o batch só pede os ids da página
        assertTrue(f.calls.get(1).body().contains("[12]"), f.calls.get(1).body());
    }

    @Test
    void criarWorkItemUsaJsonPatchComPaiETextoEscapado() throws Exception {
        Fake f = new Fake(c -> ok("{\"id\":99,\"fields\":{\"System.WorkItemType\":\"User Story\",\"System.Title\":\"T\",\"System.TeamProject\":\"P\"}}"));
        Map<String, Object> r = json(ado(f, "P").call("criar_work_item", Map.of("tipo", "User Story", "titulo", "T",
                "descricao", "<script>x</script>\nlinha", "responsavel", "ana@x.com", "prioridade", 2, "tags", "a;b", "pai", 5,
                "area", "P\\Area", "iteracao", "P\\Sprint 1")));
        Call c = f.calls.stream().filter(x -> x.method().equals("POST")).findFirst().orElseThrow();
        assertTrue(c.path().startsWith("/acme/P/_apis/wit/workitems/$User%20Story?"), c.path());
        assertEquals("application/json-patch+json", c.headers().get("Content-Type"));
        String b = c.body();
        assertTrue(b.contains("&lt;script&gt;") && b.contains("<br>") && !b.contains("<script>"), b);
        assertTrue(b.contains("System.LinkTypes.Hierarchy-Reverse") && b.contains("/_apis/wit/workItems/5"), b);
        assertTrue(b.contains("Microsoft.VSTS.Common.Priority") && b.contains("System.IterationPath"), b);
        assertEquals(Boolean.TRUE, r.get("criado"));
        assertThrows(BusinessException.class, () -> ado(f, "P").call("criar_work_item", Map.of("tipo", "Bug", "titulo", "x", "prioridade", 9)));
        assertThrows(BusinessException.class, () -> ado(f, null).call("criar_work_item", Map.of("tipo", "Bug", "titulo", "x")));
    }

    @Test
    void atualizarEComentarWorkItem() throws Exception {
        Fake f = new Fake(c -> {
            if (c.path().contains("fields=System.TeamProject")) return ok("{\"id\":7,\"fields\":{\"System.TeamProject\":\"P\"}}");
            if (c.path().contains("/comments")) return ok("{\"id\":3}");
            return ok("{\"id\":7,\"fields\":{\"System.State\":\"Closed\",\"System.TeamProject\":\"P\"}}");
        });
        AzureDevOps a = ado(f, null);
        a.call("atualizar_work_item", Map.of("id", 7, "estado", "Closed", "tags", "x"));
        Call up = f.calls.get(0);
        assertEquals("PATCH", up.method());
        assertTrue(up.path().startsWith("/acme/_apis/wit/workitems/7?") && up.body().contains("System.State"), up.path());
        assertThrows(BusinessException.class, () -> a.call("atualizar_work_item", Map.of("id", 7)));

        Map<String, Object> r = json(a.call("comentar_work_item", Map.of("id", "#7", "texto", "oi <b>")));
        Call com = f.calls.get(f.calls.size() - 1);
        assertTrue(com.path().startsWith("/acme/P/_apis/wit/workItems/7/comments"), com.path());
        assertTrue(com.body().contains("oi &lt;b&gt;"));
        assertEquals(ORG + "/P/_workitems/edit/7", r.get("link"));
    }

    @Test
    void commitsComFiltrosEPaginacao() throws Exception {
        Fake f = new Fake(c -> ok("{\"value\":[{\"commitId\":\"abcdef1234567890abcdef1234567890abcdef12\",\"comment\":\"fix: x\\n\\ncorpo\","
                + "\"author\":{\"name\":\"Ana\",\"email\":\"a@x.com\",\"date\":\"2025-01-02T00:00:00Z\"}}]}"));
        Map<String, Object> r = json(ado(f, "P").call("listar_commits", Map.of("repositorio", "api", "branch", "main",
                "autor", "Ana", "de", "2025-01-01", "limite", 1)));
        String p = f.calls.get(0).path();
        assertTrue(p.contains("/acme/P/_apis/git/repositories/api/commits?") && p.contains("searchCriteria.$top=1")
                && p.contains("searchCriteria.itemVersion.version=main") && p.contains("searchCriteria.author=Ana")
                && p.contains("searchCriteria.fromDate=2025-01-01"), p);
        Map<?, ?> c = (Map<?, ?>) ((List<?>) r.get("itens")).get(0);
        assertEquals("abcdef12", c.get("hash_curto"));
        assertEquals("fix: x", c.get("mensagem"));
        assertEquals(ORG + "/P/_git/api/commit/abcdef1234567890abcdef1234567890abcdef12", c.get("link"));
        assertEquals(Boolean.TRUE, r.get("tem_mais"));
    }

    static String build(int id, String result) {
        return "{\"value\":[{\"id\":" + id + ",\"buildNumber\":\"2025." + id + "\",\"status\":\"completed\",\"result\":\"" + result + "\","
                + "\"sourceBranch\":\"refs/heads/main\",\"sourceVersion\":\"0123456789abcdef0123456789abcdef01234567\","
                + "\"definition\":{\"name\":\"CI\"},\"project\":{\"name\":\"P\"},\"repository\":{\"name\":\"api\",\"type\":\"TfsGit\"},"
                + "\"requestedFor\":{\"displayName\":\"Ana\"},\"finishTime\":\"2025-01-02T10:00:00Z\","
                + "\"_links\":{\"web\":{\"href\":\"" + ORG + "/P/_build/results?buildId=" + id + "\"}}}]}";
    }

    @Test
    void ultimoBuildPadraoEBemSucedidoComHashELink() throws Exception {
        Fake f = new Fake(c -> {
            if (c.path().contains("/_apis/pipelines")) return ok("{\"value\":[{\"id\":4,\"name\":\"CI\"},{\"id\":5,\"name\":\"Deploy\"}]}");
            return ok(build(42, "succeeded"));
        });
        Map<String, Object> r = json(ado(f, "P").call("ultimo_build", Map.of("pipeline", "ci", "branch", "main")));
        Call b = f.calls.get(f.calls.size() - 1);
        assertTrue(b.path().contains("definitions=4") && b.path().contains("resultFilter=succeeded") && b.path().contains("statusFilter=completed")
                && b.path().contains("branchName=refs%2Fheads%2Fmain") && b.path().contains("$top=1"), b.path());
        assertEquals("0123456789abcdef0123456789abcdef01234567", r.get("hash"));
        assertEquals("01234567", r.get("hash_curto"));
        assertEquals("main", r.get("branch"));
        assertEquals("succeeded", r.get("resultado"));
        assertTrue(String.valueOf(r.get("link")).endsWith("buildId=42"));
        assertTrue(String.valueOf(r.get("link_commit")).contains("/_git/api/commit/0123456789"));

        // pipeline ambíguo/inexistente não chuta
        assertThrows(BusinessException.class, () -> ado(f, "P").call("ultimo_build", Map.of("pipeline", "nao-existe")));

        Fake vazio = new Fake(c -> c.path().contains("/_apis/pipelines") ? ok("{\"value\":[{\"id\":4,\"name\":\"CI\"}]}") : ok("{\"value\":[]}"));
        Map<String, Object> v = json(ado(vazio, "P").call("ultimo_build", Map.of("pipeline", "4")));
        assertEquals(Boolean.FALSE, v.get("encontrado"));
    }

    @Test
    void resumoVarreTodosOsProjetosEmParaleloComLimite() throws Exception {
        StringBuilder defs = new StringBuilder();
        Fake f = new Fake(c -> {
            String p = c.path();
            if (p.startsWith("/acme/_apis/projects")) return ok("{\"value\":[{\"name\":\"P1\"},{\"name\":\"P2\"}]}");
            if (p.contains("/_apis/pipelines")) {
                String proj = p.startsWith("/acme/P1") ? "P1" : "P2";
                StringBuilder sb = new StringBuilder("{\"value\":[");
                for (int i = 1; i <= 8; i++) sb.append(i > 1 ? "," : "").append("{\"id\":").append(i).append(",\"name\":\"").append(proj).append("-pipe").append(i).append("\"}");
                return ok(sb.append("]}").toString());
            }
            return ok(build(7, "failed"));
        });
        f.delayMs = 30;
        Map<String, Object> o = Map.of("limite", 200);
        String tabela = ado(f, null).call("resumo_ultimos_builds", o).text();
        assertTrue(tabela.startsWith("| Projeto | Pipeline | Branch | Hash curto | Hash completo | Resultado | Data | Link |"), tabela);
        assertEquals(16, tabela.lines().filter(l -> l.startsWith("| P1 |") || l.startsWith("| P2 |")).count(), tabela);
        assertTrue(tabela.contains("0123456789abcdef0123456789abcdef01234567") && tabela.contains("01234567") && tabela.contains("failed"));
        assertTrue(tabela.contains("P2-pipe8"));
        assertTrue(f.maxRunning.get() > 1, "deveria chamar em paralelo");
        assertTrue(f.maxRunning.get() <= AzureDevOps.CONCURRENCY, "limite de concorrência: " + f.maxRunning.get());
        // uma chamada de build por pipeline (16) + projetos + 2 listas de pipelines
        assertEquals(16, f.calls.stream().filter(c -> c.path().contains("/build/builds")).count());
    }

    @Test
    void resumoNaoFalhaPorUmProjetoSemPermissao() throws Exception {
        Fake f = new Fake(c -> {
            String p = c.path();
            if (p.startsWith("/acme/_apis/projects")) return ok("{\"value\":[{\"name\":\"P1\"}]}");
            if (p.contains("/_apis/pipelines")) return ok("{\"value\":[{\"id\":1,\"name\":\"A\"},{\"id\":2,\"name\":\"B\"}]}");
            if (p.contains("definitions=2")) return status(403, "{}");
            return ok(build(1, "succeeded"));
        });
        String t = ado(f, null).call("resumo_ultimos_builds", Map.of()).text();
        assertTrue(t.contains("| P1 | A |") && t.contains("| P1 | B |") && t.contains("erro:"), t);
    }

    @Test
    void verPullRequestEVerBuild() throws Exception {
        Fake f = new Fake(c -> {
            String p = c.path();
            if (p.startsWith("/acme/_apis/git/pullrequests/9")) return ok("{\"pullRequestId\":9,\"title\":\"T\",\"status\":\"active\","
                    + "\"sourceRefName\":\"refs/heads/feat\",\"targetRefName\":\"refs/heads/main\",\"createdBy\":{\"displayName\":\"Ana\"},"
                    + "\"repository\":{\"id\":\"rid\",\"name\":\"api\",\"project\":{\"name\":\"P\"}},"
                    + "\"reviewers\":[{\"displayName\":\"Beto\",\"vote\":10}],\"mergeStatus\":\"succeeded\"}");
            if (p.contains("/pullrequests/9/commits")) return ok("{\"value\":[{\"commitId\":\"aaaaaaaaaaaaaaaa\",\"comment\":\"c1\",\"author\":{\"name\":\"Ana\"}}]}");
            if (p.contains("/timeline")) return ok("{\"records\":[{\"name\":\"Build\",\"type\":\"Task\",\"result\":\"failed\","
                    + "\"issues\":[{\"type\":\"error\",\"message\":\"boom\"}]},{\"name\":\"ok\",\"result\":\"succeeded\"}]}");
            if (p.contains("/artifacts")) return ok("{\"value\":[{\"name\":\"drop\"}]}");
            return ok(build(3, "failed").replace("{\"value\":[", "").replaceAll("\\]}$", ""));
        });
        AzureDevOps a = ado(f, "P");
        Map<String, Object> pr = json(a.call("ver_pull_request", Map.of("id", 9)));
        assertEquals("feat", pr.get("origem"));
        assertEquals("main", pr.get("destino"));
        assertEquals(ORG + "/P/_git/api/pullrequest/9", pr.get("link"));
        assertEquals("aprovou", ((Map<?, ?>) ((List<?>) pr.get("revisores")).get(0)).get("voto"));
        assertEquals(1, ((List<?>) pr.get("commits")).size());

        Map<String, Object> b = json(a.call("ver_build", Map.of("id", 3)));
        assertEquals(1, ((List<?>) b.get("etapas_com_falha")).size());
        assertEquals(List.of("drop"), b.get("artefatos"));
        assertEquals("01234567", b.get("hash_curto"));
    }

    @Test
    void ferramentaDesconhecidaERepositorioObrigatorio() {
        Fake f = new Fake(c -> ok("{}"));
        assertThrows(BusinessException.class, () -> ado(f, "P").call("excluir_work_item", Map.of("id", 1)));
        assertThrows(BusinessException.class, () -> ado(f, "P").call("listar_commits", Map.of()));
        assertTrue(f.calls.isEmpty());
    }


    // ---------- campos extras, obrigatórios, validação e lote ----------

    static final String TASK_FIELDS = "{\"value\":["
            + "{\"referenceName\":\"System.Title\",\"name\":\"Title\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"System.State\",\"name\":\"State\",\"alwaysRequired\":true,\"defaultValue\":\"To Do\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.RemainingWork\",\"name\":\"Remaining Work\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.OriginalEstimate\",\"name\":\"Original Estimate\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"Microsoft.VSTS.Common.Activity\",\"name\":\"Activity\",\"alwaysRequired\":true,"
            + "\"allowedValues\":[\"Development\",\"Testing\",\"Design\"]},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.DueDate\",\"name\":\"Due Date\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Common.Priority\",\"name\":\"Priority\"}]}";
    static final String ALL_FIELDS = "{\"value\":["
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.RemainingWork\",\"type\":\"double\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.OriginalEstimate\",\"type\":\"double\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Common.Activity\",\"type\":\"string\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.DueDate\",\"type\":\"dateTime\"},"
            + "{\"referenceName\":\"Microsoft.VSTS.Common.Priority\",\"type\":\"integer\"}]}";

    /** API simulada de Task com campos obrigatórios; cada POST de criação devolve um id novo. */
    static Fake taskApi(AtomicInteger ids) {
        return new Fake(c -> {
            String p = c.path();
            if (p.contains("/workitemtypes/Task/fields")) return ok(TASK_FIELDS);
            if (p.contains("/_apis/wit/fields")) return ok(ALL_FIELDS);
            if (c.method().equals("POST") && p.contains("validateOnly=true")) return ok("{\"id\":0,\"fields\":{}}");
            if (c.method().equals("POST") && p.contains("/workitems/$Task")) {
                if (c.body().contains("FALHA")) return status(400, "{\"message\":\"TF401320: Rule Error for field Remaining Work. Error code: Required, InvalidEmpty.\\nOne additional error occurred during validation of the work item.\"}");
                int id = ids.incrementAndGet();
                return ok("{\"id\":" + id + ",\"fields\":{\"System.WorkItemType\":\"Task\",\"System.Title\":\"T\",\"System.TeamProject\":\"Guardian\"}}");
            }
            return ok("{}");
        });
    }

    @Test
    void campoObrigatorioFaltandoListaTodosEnaoEnviaNada() throws Exception {
        Fake f = taskApi(new AtomicInteger());
        BusinessException e = assertThrows(BusinessException.class, () -> ado(f, "Guardian").call("criar_work_item", Map.of("tipo", "Task", "titulo", "Fazer x")));
        String m = e.getMessage();
        assertTrue(m.contains("Remaining Work") && m.contains("Microsoft.VSTS.Scheduling.RemainingWork"), m);
        assertTrue(m.contains("Original Estimate") && m.contains("Activity"), m);
        assertTrue(m.contains("Development, Testing, Design"), m);
        assertFalse(m.contains("Title") && m.contains("System.Title"), "Title vem do parâmetro; State tem padrão");
        assertFalse(m.contains("System.State"), m);
        assertTrue(m.contains("campos_invalidos"), m);
        assertTrue(f.calls.stream().noneMatch(c -> c.method().equals("POST")), "nada deve ser criado");
    }

    @Test
    void camposExtrasPorReferenceNameENomeAmigavelComTipoValidado() throws Exception {
        AtomicInteger ids = new AtomicInteger();
        Fake f = taskApi(ids);
        Map<String, Object> r = json(ado(f, "Guardian").call("criar_work_item", Map.of("tipo", "Task", "titulo", "Fazer x",
                "campos_extras", Map.of("Microsoft.VSTS.Scheduling.RemainingWork", 8, "original estimate", "6,5", "Activity", "development"))));
        assertEquals(Boolean.TRUE, r.get("criado"));
        Call post = f.calls.stream().filter(x -> x.method().equals("POST")).findFirst().orElseThrow();
        String b = post.body();
        assertTrue(b.contains("/fields/Microsoft.VSTS.Scheduling.RemainingWork") && b.contains("\"value\":8"), b);
        assertTrue(b.contains("/fields/Microsoft.VSTS.Scheduling.OriginalEstimate") && b.contains("6.5"), b);
        assertTrue(b.contains("\"value\":\"Development\""), "usa a grafia da lista permitida: " + b);

        // tipo e lista de valores
        BusinessException e = assertThrows(BusinessException.class, () -> ado(f, "Guardian").call("criar_work_item", Map.of("tipo", "Task", "titulo", "x",
                "campos_extras", Map.of("Remaining Work", "muito", "Original Estimate", 1, "Activity", "Cooking", "Campo Inexistente", 1))));
        String m = e.getMessage();
        assertTrue(m.contains("esperado número") && m.contains("fora da lista permitida") && m.contains("campo não existe"), m);
        assertEquals(1, f.calls.stream().filter(x -> x.method().equals("POST")).count());
    }

    @Test
    void camposDeTipoEmCacheEFerramentasDeDescoberta() throws Exception {
        Fake f = taskApi(new AtomicInteger());
        AzureDevOps a = ado(f, "Guardian");
        Map<String, Object> r = json(a.call("campos_work_item", Map.of("tipo", "Task")));
        assertEquals(List.of("Microsoft.VSTS.Common.Activity", "Microsoft.VSTS.Scheduling.OriginalEstimate", "Microsoft.VSTS.Scheduling.RemainingWork"),
                ((List<?>) r.get("informar_na_criacao")).stream().sorted().toList());
        Map<?, ?> first = (Map<?, ?>) ((List<?>) r.get("campos")).get(0);
        assertEquals(Boolean.TRUE, first.get("obrigatorio"));
        Map<?, ?> rw = ((List<?>) r.get("campos")).stream().map(x -> (Map<?, ?>) x)
                .filter(x -> "Remaining Work".equals(x.get("nome"))).findFirst().orElseThrow();
        assertEquals("double", rw.get("tipo"));
        Map<String, Object> so = json(a.call("campos_work_item", Map.of("tipo", "task", "somente_obrigatorios", true)));
        assertEquals(5L, so.get("total")); // Title, State, Remaining, Original, Activity
        assertEquals(1, f.calls.stream().filter(c -> c.path().contains("/workitemtypes/")).count(), "segunda leitura vem do cache");

        Fake g = new Fake(c -> ok("{\"value\":[{\"name\":\"Task\",\"referenceName\":\"Microsoft.VSTS.WorkItemTypes.Task\",\"description\":\"d\"},{\"name\":\"Bug\"}]}"));
        Map<String, Object> t = json(ado(g, "Guardian").call("tipos_work_item", Map.of()));
        assertEquals(2L, t.get("total"));
        assertTrue(g.calls.get(0).path().startsWith("/acme/Guardian/_apis/wit/workitemtypes?"));
        assertThrows(BusinessException.class, () -> ado(new Fake(c -> status(404, "{}")), "G").call("campos_work_item", Map.of("tipo", "Nada")));
    }

    @Test
    void validarApenasUsaValidateOnlyENaoCria() throws Exception {
        Fake f = taskApi(new AtomicInteger());
        AzureDevOps a = ado(f, "Guardian");
        Map<String, Object> ex = Map.of("Remaining Work", 4, "Original Estimate", 4, "Activity", "Testing");
        assertTrue(a.preflight("criar_work_item", Map.of("tipo", "Task", "titulo", "x", "campos_extras", ex, "validar_apenas", true)));
        assertFalse(a.preflight("criar_work_item", Map.of("tipo", "Task", "titulo", "x", "campos_extras", ex)));
        assertFalse(a.preflight("comentar_work_item", Map.of("id", 1, "texto", "x")));
        assertTrue(f.calls.stream().noneMatch(c -> c.method().equals("POST")), "preflight nunca envia");

        Map<String, Object> r = json(a.call("criar_work_item", Map.of("tipo", "Task", "titulo", "x", "campos_extras", ex, "validar_apenas", true)));
        assertEquals(Boolean.TRUE, r.get("validado"));
        assertEquals(Boolean.FALSE, r.get("criado"));
        Call post = f.calls.stream().filter(x -> x.method().equals("POST")).findFirst().orElseThrow();
        assertTrue(post.path().contains("validateOnly=true"), post.path());
        // validar_apenas também confere os obrigatórios
        assertThrows(BusinessException.class, () -> a.call("criar_work_item", Map.of("tipo", "Task", "titulo", "x", "validar_apenas", true)));
    }

    @Test
    void erro400DaApiMostraTodosOsCamposDaResposta() throws Exception {
        String body = "{\"message\":\"TF401320: Rule Error for field Remaining Work. Error code: Required, InvalidEmpty.\\nOne additional error occurred during validation of the work item.\","
                + "\"customProperties\":{\"RuleValidationErrors\":["
                + "{\"fieldReferenceName\":\"Microsoft.VSTS.Scheduling.RemainingWork\",\"fieldStatusFlags\":\"InvalidEmpty, Required\",\"errorMessage\":\"x\"},"
                + "{\"fieldReferenceName\":\"Microsoft.VSTS.Common.Activity\",\"fieldStatusFlags\":\"InvalidListValue\"}]}}";
        Fake f = new Fake(c -> c.path().contains("/workitemtypes/") ? ok(TASK_FIELDS) : c.method().equals("PATCH") ? status(400, body) : ok("{}"));
        BusinessException e = assertThrows(BusinessException.class, () -> ado(f, "G").call("atualizar_work_item",
                Map.of("id", 5, "estado", "Done")));
        String m = e.getMessage();
        assertTrue(m.contains("2 campo(s)") && m.contains("Microsoft.VSTS.Scheduling.RemainingWork") && m.contains("Microsoft.VSTS.Common.Activity"), m);
        assertTrue(m.contains("obrigatório e vazio") && m.contains("fora da lista permitida"), m);
        assertTrue(m.contains("outros erros que não detalhou"), m);

        // só o texto TF401320 (sem customProperties): ainda extrai o campo
        Fake g = new Fake(c -> status(400, "{\"message\":\"TF401320: Rule Error for field Remaining Work. Error code: Required, InvalidEmpty.\"}"));
        e = assertThrows(BusinessException.class, () -> ado(g, "G").call("atualizar_work_item", Map.of("id", 5, "estado", "Done")));
        assertTrue(e.getMessage().contains("Remaining Work") && e.getMessage().contains("obrigatório e vazio"), e.getMessage());
        assertFalse(e.getMessage().contains(PAT));
    }

    @Test
    void atualizarComCamposExtrasConverteNomeAmigavel() throws Exception {
        Fake f = new Fake(c -> {
            String p = c.path();
            if (p.contains("fields=System.TeamProject,System.WorkItemType")) return ok("{\"fields\":{\"System.TeamProject\":\"Guardian\",\"System.WorkItemType\":\"Task\"}}");
            if (p.contains("/workitemtypes/Task/fields")) return ok(TASK_FIELDS);
            if (p.contains("/_apis/wit/fields")) return ok(ALL_FIELDS);
            return ok("{\"id\":7,\"fields\":{\"System.TeamProject\":\"Guardian\"}}");
        });
        json(ado(f, null).call("atualizar_work_item", Map.of("id", 7, "campos_extras", Map.of("Remaining Work", 2))));
        Call up = f.calls.stream().filter(x -> x.method().equals("PATCH")).findFirst().orElseThrow();
        assertTrue(up.body().contains("/fields/Microsoft.VSTS.Scheduling.RemainingWork") && up.body().contains("\"value\":2"), up.body());
    }

    @Test
    void loteValidaTudoAntesECriaItemAItemComSucessoParcial() throws Exception {
        AtomicInteger ids = new AtomicInteger();
        Fake f = taskApi(ids);
        AzureDevOps a = ado(f, "Guardian");
        Map<String, Object> extras = Map.of("Remaining Work", 3, "Original Estimate", 3, "Activity", "Design");
        Map<String, Object> ruim = Map.of("tipo", "Task", "titulo", "sem campos");

        // um item inválido: ninguém é enviado e todos os problemas aparecem (item a item)
        BusinessException e = assertThrows(BusinessException.class, () -> a.call("criar_work_items_lote", Map.of("itens",
                List.of(Map.of("tipo", "Task", "titulo", "ok", "campos_extras", extras), ruim, ruim))));
        assertTrue(e.getMessage().contains("2 de 3") && e.getMessage().contains("Item 2") && e.getMessage().contains("Item 3")
                && e.getMessage().contains("Remaining Work"), e.getMessage());
        assertTrue(f.calls.stream().noneMatch(c -> c.method().equals("POST")));
        assertTrue(a.preflight("criar_work_items_lote", Map.of("itens", List.of(Map.of("tipo", "Task", "titulo", "ok", "campos_extras", extras)))) == false);
        assertThrows(BusinessException.class, () -> a.preflight("criar_work_items_lote", Map.of("itens", List.of(ruim))));

        // sucesso parcial: o 2º falha na API (400) e o 3º continua
        McpClient.CallResult r = a.call("criar_work_items_lote", Map.of("itens", List.of(
                Map.of("tipo", "Task", "titulo", "um", "campos_extras", extras),
                Map.of("tipo", "Task", "titulo", "FALHA", "campos_extras", extras),
                Map.of("tipo", "Task", "titulo", "tres", "campos_extras", extras))));
        assertTrue(r.isError(), "há falha: o chamador deve ver o aviso");
        Map<String, Object> o = json(r);
        assertEquals(2L, o.get("criados"));
        assertEquals(1L, o.get("falhas"));
        List<?> itens = (List<?>) o.get("itens");
        assertEquals(1L, ((Map<?, ?>) itens.get(0)).get("id"));
        assertTrue(String.valueOf(((Map<?, ?>) itens.get(0)).get("link")).endsWith("/Guardian/_workitems/edit/1"));
        assertEquals(Boolean.FALSE, ((Map<?, ?>) itens.get(1)).get("criado"));
        assertTrue(String.valueOf(((Map<?, ?>) itens.get(1)).get("erro")).contains("Remaining Work"));
        assertEquals(2L, ((Map<?, ?>) itens.get(2)).get("id"));

        // limites do lote
        List<Object> muitos = new ArrayList<>();
        for (int i = 0; i < 51; i++) muitos.add(Map.of("tipo", "Task", "titulo", "t" + i, "campos_extras", extras));
        assertThrows(BusinessException.class, () -> a.call("criar_work_items_lote", Map.of("itens", muitos)));
        assertThrows(BusinessException.class, () -> a.call("criar_work_items_lote", Map.of("itens", List.of())));
    }

    @Test
    void loteRespeitaLimiteDeRequisicoesEParaOsRestantes() throws Exception {
        AtomicInteger ids = new AtomicInteger();
        AtomicInteger posts = new AtomicInteger();
        Fake f = new Fake(c -> {
            String p = c.path();
            if (p.contains("/workitemtypes/Bug/fields")) return ok("{\"value\":[]}");
            if (p.contains("/_apis/wit/fields")) return ok("{\"value\":[]}");
            if (c.method().equals("POST")) {
                if (posts.incrementAndGet() == 2) return new AzureDevOpsApi.Resp(429, "{}", Map.of("retry-after", "600"));
                return ok("{\"id\":" + ids.incrementAndGet() + ",\"fields\":{\"System.TeamProject\":\"P\"}}");
            }
            return ok("{}");
        });
        Map<String, Object> o = json(ado(f, "P").call("criar_work_items_lote", Map.of("itens", List.of(
                Map.of("tipo", "Bug", "titulo", "a"), Map.of("tipo", "Bug", "titulo", "b"), Map.of("tipo", "Bug", "titulo", "c")))));
        assertEquals(1L, o.get("criados"));
        assertEquals(1L, o.get("falhas"));
        assertEquals(1L, o.get("nao_executados"));
        assertEquals(2, posts.get(), "depois do 429 o lote para");
    }

    @Test
    void resumoDaAprovacaoMostraProjetoTipoETitulo() {
        String r = ApprovalSummary.of("azure_devops__criar_work_item", MiniJson.stringify(Map.of("projeto", "Guardian", "tipo", "Task",
                "titulo", "Fazer login", "campos_extras", Map.of("Microsoft.VSTS.Scheduling.RemainingWork", 8))));
        assertTrue(r.contains("Guardian") && r.contains("Task") && r.contains("Fazer login") && r.contains("RemainingWork=8"), r);
        String l = ApprovalSummary.of("azure_devops__criar_work_items_lote", MiniJson.stringify(Map.of("projeto", "Guardian",
                "itens", List.of(Map.of("tipo", "Task", "titulo", "A"), Map.of("tipo", "Bug", "titulo", "B")))));
        assertTrue(l.contains("2 item(ns)") && l.contains("1. Tipo: Task") && l.contains("2. Tipo: Bug"), l);
        assertNull(ApprovalSummary.of("geomis__outra", "{}"));
        assertNull(ApprovalSummary.of("azure_devops__criar_work_item", "não é json"));
    }

    @Test
    void htmlViraTextoSimples() {
        assertEquals("a\nb & c", AzureDevOps.text("<div>a<br>b &amp; c</div>"));
    }
}
