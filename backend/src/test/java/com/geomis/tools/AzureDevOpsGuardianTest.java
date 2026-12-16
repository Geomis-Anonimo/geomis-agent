package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.geomis.tools.AzureDevOpsTest.ado;
import static com.geomis.tools.AzureDevOpsTest.json;
import static com.geomis.tools.AzureDevOpsTest.ok;
import static org.junit.jupiter.api.Assertions.*;

/** Cenário do projeto Guardian: Task com AreaId/IterationId, Due Date, Complexidade e lote. REGRAS.md 12.8. */
class AzureDevOpsGuardianTest {
    static final String FIELDS = "{\"value\":["
            + "{\"referenceName\":\"System.Title\",\"name\":\"Title\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"System.AreaId\",\"name\":\"Area ID\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"System.IterationId\",\"name\":\"Iteration ID\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"Microsoft.VSTS.Scheduling.DueDate\",\"name\":\"Due Date\",\"alwaysRequired\":true},"
            + "{\"referenceName\":\"Custom.Complexidade\",\"name\":\"Complexidade\",\"alwaysRequired\":true,"
            + "\"allowedValues\":[\"Baixa\",\"Média\",\"Alta\"]}]}";
    static final String ALL = "{\"value\":[{\"referenceName\":\"Microsoft.VSTS.Scheduling.DueDate\",\"type\":\"dateTime\"},"
            + "{\"referenceName\":\"Custom.Complexidade\",\"type\":\"string\"}]}";
    static final String AREAS = "{\"name\":\"Guardian\",\"children\":[{\"name\":\"Web\"}]}";
    static final String ITERS = "{\"name\":\"Guardian\",\"children\":[{\"name\":\"Sprint 2 2026\"},{\"name\":\"Sprint 3 2026\"}]}";

    @BeforeEach
    void limpar() { AzureDevOps.clearCache(); }

    static AzureDevOpsTest.Fake api(AtomicInteger ids) {
        return new AzureDevOpsTest.Fake(c -> {
            String p = c.path();
            if (p.contains("/workitemtypes/Task/fields")) return ok(FIELDS);
            if (p.contains("/classificationnodes/areas")) return ok(AREAS);
            if (p.contains("/classificationnodes/iterations")) return ok(ITERS);
            if (p.contains("/teamsettings/iterations")) return ok("{\"value\":[{\"name\":\"Sprint 3 2026\",\"path\":\"Guardian\\\\Sprint 3 2026\"}]}");
            if (p.contains("/_apis/wit/fields")) return ok(ALL);
            if (c.method().equals("POST")) {
                int id = ids.incrementAndGet();
                return ok("{\"id\":" + id + ",\"fields\":{\"System.WorkItemType\":\"Task\",\"System.TeamProject\":\"Guardian\"}}");
            }
            return ok("{}");
        });
    }

    static Map<String, Object> task(String titulo) {
        return Map.of("tipo", "Task", "titulo", titulo, "area", "Guardian", "iteracao", "Guardian\\Sprint 2 2026",
                "campos_extras", Map.of("Complexidade", "Alta", "Due Date", "2027-01-15"));
    }

    @Test
    void catalogoTraCamposExtrasECamposWorkItemELote() {
        Map<String, McpClient.RemoteTool> by = new java.util.HashMap<>();
        AzureDevOps.tools().forEach(t -> by.put(t.name(), t));
        for (String n : List.of("criar_work_item", "atualizar_work_item")) {
            Map<?, ?> props = (Map<?, ?>) by.get(n).inputSchema().get("properties");
            assertTrue(props.containsKey("campos_extras"), n);
        }
        assertTrue(by.containsKey("campos_work_item") && by.containsKey("criar_work_items_lote"));
        assertEquals(ToolPolicy.ALLOW, ToolPolicy.defaultPermission("campos_work_item", by.get("campos_work_item").readOnlyHint(), by.get("campos_work_item").destructiveHint()));
        assertEquals(ToolPolicy.ASK, ToolPolicy.defaultPermission("criar_work_items_lote", by.get("criar_work_items_lote").readOnlyHint(), by.get("criar_work_items_lote").destructiveHint()));
    }

    @Test
    void areaIdEIterationIdNaoSaoCobradosEDueDateViraSaoPaulo() throws Exception {
        AzureDevOpsTest.Fake f = api(new AtomicInteger());
        AzureDevOps a = ado(f, "Guardian");
        assertFalse(a.preflight("criar_work_item", task("x")));
        Map<String, Object> r = json(a.call("criar_work_item", task("Corrigir CVE")));
        assertEquals(Boolean.TRUE, r.get("criado"));
        String body = f.calls.stream().filter(c -> c.method().equals("POST")).findFirst().orElseThrow().body();
        assertTrue(body.contains("2027-01-15T00:00:00-03:00"), body);
        assertTrue(body.contains("Custom.Complexidade") && body.contains("Alta"), body);
        assertFalse(body.contains("AreaId") || body.contains("IterationId"), body);
    }

    @Test
    void conversaoDeDatas() {
        assertEquals("2027-01-15T00:00:00-03:00", AzureDevOps.isoDate("2027-01-15"));
        assertEquals("2027-01-15T10:30:00-03:00", AzureDevOps.isoDate("2027-01-15T10:30:00"));
        assertEquals("2027-01-15T10:30:00Z", AzureDevOps.isoDate("2027-01-15T10:30:00Z"));
        assertNull(AzureDevOps.isoDate("15/01/2027"));
    }

    @Test
    void caminhoInexistenteListaOsValidos() {
        AzureDevOps a = ado(api(new AtomicInteger()), "Guardian");
        Map<String, Object> t = new java.util.HashMap<>(task("x"));
        t.put("iteracao", "Guardian\\Sprint 9 2030");
        BusinessException e = assertThrows(BusinessException.class, () -> a.call("criar_work_item", t));
        assertTrue(e.getMessage().contains("não existe") && e.getMessage().contains("Guardian\\Sprint 2 2026"), e.getMessage());
    }

    @Test
    void semAreaEIteracaoUsaRaizEIteracaoAtualEAvisa() throws Exception {
        AzureDevOpsTest.Fake f = api(new AtomicInteger());
        Map<String, Object> r = json(ado(f, "Guardian").call("criar_work_item",
                Map.of("tipo", "Task", "titulo", "x", "campos_extras", Map.of("Complexidade", "Baixa", "Due Date", "2027-01-15"))));
        String avisos = String.valueOf(r.get("avisos"));
        assertTrue(avisos.contains("área raiz") && avisos.contains("Guardian\\Sprint 3 2026"), avisos);
        assertTrue(f.calls.stream().filter(c -> c.method().equals("POST")).findFirst().orElseThrow().body().contains("Sprint 3 2026"));
    }

    @Test
    void campoCustomizadoComListaPermitida() {
        AzureDevOps a = ado(api(new AtomicInteger()), "Guardian");
        BusinessException e = assertThrows(BusinessException.class, () -> a.call("criar_work_item", Map.of("tipo", "Task", "titulo", "x",
                "campos_extras", Map.of("Complexidade", "Gigante", "Due Date", "2027-01-15"))));
        assertTrue(e.getMessage().contains("Custom.Complexidade") && e.getMessage().contains("Baixa, Média, Alta"), e.getMessage());
    }

    @Test
    void campoDueDateObrigatorioSemValorContinuaSendoCobrado() {
        AzureDevOps a = ado(api(new AtomicInteger()), "Guardian");
        BusinessException e = assertThrows(BusinessException.class, () -> a.preflight("criar_work_item", Map.of("tipo", "Task", "titulo", "x",
                "area", "Guardian", "iteracao", "Guardian\\Sprint 2 2026")));
        assertTrue(e.getMessage().contains("Due Date") && e.getMessage().contains("Complexidade"), e.getMessage());
        assertFalse(e.getMessage().contains("System.AreaId") || e.getMessage().contains("System.IterationId"), e.getMessage());
    }

    @Test
    void lote17TasksComUmaAprovacaoSo() throws Exception {
        AtomicInteger ids = new AtomicInteger();
        AzureDevOpsTest.Fake f = api(ids);
        AzureDevOps a = ado(f, "Guardian");
        List<Object> itens = new ArrayList<>();
        for (int i = 1; i <= 17; i++) itens.add(task("CVE " + i));
        Map<String, Object> args = Map.of("projeto", "Guardian", "itens", itens);

        assertFalse(a.preflight("criar_work_items_lote", args), "valida tudo antes e exige aprovação (uma só)");
        assertTrue(f.calls.stream().noneMatch(c -> c.method().equals("POST")));
        String resumo = ApprovalSummary.of("azure_devops__criar_work_items_lote", MiniJson.stringify(args));
        assertTrue(resumo.contains("17 item(ns)") && resumo.contains("Guardian") && resumo.contains("CVE 1"), resumo);

        Map<String, Object> o = json(a.call("criar_work_items_lote", args));
        assertEquals(17L, o.get("criados"));
        assertEquals(0L, o.get("falhas"));
        assertEquals(17, f.calls.stream().filter(c -> c.method().equals("POST")).count());
        Map<?, ?> ultimo = (Map<?, ?>) ((List<?>) o.get("itens")).get(16);
        assertEquals(17L, ultimo.get("id"));
        assertTrue(String.valueOf(ultimo.get("link")).endsWith("/_workitems/edit/17"));
    }
}
