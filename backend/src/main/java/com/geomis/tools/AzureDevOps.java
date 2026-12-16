package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Ferramentas do Azure DevOps (boards, repos e pipelines) sobre a API REST, expostas como o servidor "azure_devops"
 * da tela de MCPs (ferramentas azure_devops__*). Leitura sem aprovação; criar/atualizar/comentar pedem aprovação do dono.
 * Não existe exclusão, disparo de pipeline, push, merge nem aprovação de PR. Ver REGRAS.md, seção 12.8.
 */
public class AzureDevOps {
    static final String API = "api-version=7.1";
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    static final int MAX_SKIP = 1000;
    /** Chamadas simultâneas do resumo (e de listagens que varrem todos os projetos). */
    static final int CONCURRENCY = 5;
    static final int MAX_PROJECTS = 100;

    private static final String SC_PROJECTS = "Project and Team (Read)";
    private static final String SC_WI_READ = "Work Items (Read)";
    private static final String SC_WI_WRITE = "Work Items (Read & Write)";
    private static final String SC_CODE = "Code (Read)";
    private static final String SC_BUILD = "Build (Read)";

    private final AzureDevOpsApi api;
    private final String defaultProject;

    public AzureDevOps(AzureDevOpsApi api, String defaultProject) {
        this.api = api;
        this.defaultProject = defaultProject == null || defaultProject.isBlank() ? null : defaultProject.trim();
    }

    // ---------- catálogo ----------

    public static List<McpClient.RemoteTool> tools() {
        List<McpClient.RemoteTool> t = new ArrayList<>();
        String proj = "Nome do projeto (vazio = projeto padrão da conexão).";
        t.add(read("listar_projetos", "Lista os projetos da organização do Azure DevOps que o PAT acessa.",
                props(), limitProps()));
        t.add(read("listar_work_items", "Lista work items (boards) com filtros. Cada item traz o link no Azure DevOps. 'projeto' = 'todos' busca em todos os projetos.",
                props("projeto", s(proj), "tipo", s("Tipo: Bug, Task, User Story, Feature, Epic…"), "estado", s("Estado exato: New, Active, Closed…"),
                        "responsavel", s("Nome ou e-mail do responsável, ou 'eu' para os meus itens, ou 'ninguem'."),
                        "iteracao", s("Caminho da iteração/sprint (veja listar_iteracoes), inclui as filhas."),
                        "area", s("Caminho da área, inclui as filhas."), "texto", s("Texto contido no título.")), limitProps()));
        t.add(read("ver_work_item", "Mostra um work item: campos principais, descrição, links e comentários recentes.",
                props("id", i("Número do work item.")), null, "id"));
        t.add(write("criar_work_item", "Cria um work item no Azure DevOps. Confere antes os campos obrigatórios do tipo (veja campos_work_item) e devolve TODOS os que faltam. "
                        + "Use 'campos_extras' para campos como Remaining Work, Original Estimate ou Activity.",
                props("projeto", s(proj), "tipo", s("Tipo: Bug, Task, User Story…"), "titulo", s("Título."), "descricao", s("Descrição (texto)."),
                        "responsavel", s("Nome ou e-mail do responsável."), "area", s("Caminho da área."), "iteracao", s("Caminho da iteração/sprint."),
                        "prioridade", i("1 (mais alta) a 4."), "tags", s("Tags separadas por ponto e vírgula."), "pai", i("Id do work item pai."),
                        "campos_extras", o(EXTRAS_DESC),
                        "validar_apenas", b("true = só valida (validateOnly do Azure DevOps): não cria nada e não pede aprovação.")),
                "tipo", "titulo"));
        t.add(write("criar_work_items_lote", "Cria vários work items (até " + MAX_BATCH + ") com UMA aprovação. Valida todos antes de pedir a aprovação; "
                        + "depois cria item a item e devolve o resultado de cada um (id + link ou erro); a falha de um não interrompe os outros.",
                props("projeto", s(proj), "itens", arr("Lista de itens; cada item aceita: tipo, titulo, descricao, responsavel, area, iteracao, prioridade, tags, pai e campos_extras."),
                        "validar_apenas", b("true = só valida todos os itens: não cria nada e não pede aprovação.")),
                "itens"));
        t.add(write("atualizar_work_item", "Atualiza um work item: estado, responsável, título, descrição, iteração, prioridade, tags e campos_extras (só o que for informado).",
                props("id", i("Número do work item."), "estado", s("Novo estado."), "responsavel", s("Novo responsável (vazio = ninguém)."),
                        "titulo", s("Novo título."), "descricao", s("Nova descrição (texto)."), "iteracao", s("Nova iteração/sprint."),
                        "prioridade", i("1 a 4."), "tags", s("Tags separadas por ponto e vírgula (substitui as atuais)."),
                        "campos_extras", o(EXTRAS_DESC)),
                "id"));
        t.add(read("tipos_work_item", "Lista os tipos de work item disponíveis no projeto (Bug, Task, User Story…).",
                props("projeto", s(proj)), null));
        t.add(read("campos_work_item", "Lista os campos de um tipo de work item no projeto: reference name, nome amigável, se é obrigatório, tipo, valor padrão e valores permitidos.",
                props("projeto", s(proj), "tipo", s("Tipo: Task, Bug, User Story…"), "somente_obrigatorios", b("true = só os campos que precisam ser informados na criação.")),
                null, "tipo"));
        t.add(write("comentar_work_item", "Adiciona um comentário a um work item.",
                props("id", i("Número do work item."), "texto", s("Texto do comentário."), "projeto", s("Opcional: o projeto é descoberto pelo item.")),
                "id", "texto"));
        t.add(read("listar_iteracoes", "Lista a sprint atual e as próximas de um time do projeto.",
                props("projeto", s(proj), "equipe", s("Time (vazio = '<projeto> Team').")), limitProps()));

        String repo = "Nome ou id do repositório.";
        t.add(read("listar_repositorios", "Lista repositórios Git (por projeto ou de todos), com branch padrão e URL.",
                props("projeto", s(proj + " 'todos' = todos os projetos.")), limitProps()));
        t.add(read("listar_branches", "Lista as branches de um repositório com o último commit de cada uma.",
                props("projeto", s(proj), "repositorio", s(repo)), limitProps(), "repositorio"));
        t.add(read("listar_commits", "Lista commits de um repositório (hash, mensagem, autor, data e link).",
                props("projeto", s(proj), "repositorio", s(repo), "branch", s("Branch (vazio = padrão)."), "autor", s("Nome ou e-mail do autor."),
                        "de", s("Data inicial ISO (2025-01-31)."), "ate", s("Data final ISO.")), limitProps(), "repositorio"));
        t.add(read("listar_pull_requests", "Lista pull requests (somente leitura).",
                props("projeto", s(proj), "repositorio", s("Opcional: nome ou id do repositório."),
                        "estado", s("ativo (padrão), concluido, abandonado ou todos."), "autor", s("Nome ou e-mail do autor.")), limitProps()));
        t.add(read("ver_pull_request", "Mostra um pull request: origem/destino, revisores, status e commits.",
                props("id", i("Número do pull request.")), null, "id"));

        String pipe = "Pipeline: id ou nome.";
        t.add(read("listar_pipelines", "Lista pipelines (por projeto ou de todos).",
                props("projeto", s(proj + " 'todos' = todos os projetos.")), limitProps()));
        t.add(read("listar_execucoes", "Lista execuções (builds): número, status, resultado, branch, hash do commit, quem disparou, início/fim e link.",
                props("projeto", s(proj), "pipeline", s(pipe), "branch", s("Branch (main ou refs/heads/main)."),
                        "status", s("em_andamento, concluido, cancelando, nao_iniciado ou todos."),
                        "resultado", s("sucesso, falha, parcial, cancelado.")), limitProps()));
        t.add(read("ultimo_build", "Último build bem-sucedido (padrão) de um pipeline ou de cada pipeline do projeto: número, hash do commit, branch, data, resultado e link.",
                props("projeto", s(proj), "pipeline", s(pipe + " Vazio = todos os pipelines do projeto."), "branch", s("Filtro de branch (opcional)."),
                        "resultado", s("sucesso (padrão), falha, parcial, cancelado ou qualquer.")), limitProps()));
        t.add(read("resumo_ultimos_builds", "Tabela com o último build de cada pipeline de todos os projetos que o PAT acessa (projeto, pipeline, branch, hash curto e completo, resultado, data).",
                props("projeto", s("Opcional: restringe a um projeto."), "somente_sucesso", b("true = último build bem-sucedido (padrão: o último de qualquer resultado).")),
                limitProps()));
        t.add(read("ver_build", "Detalhes de um build: dados, etapas com falha e nomes dos artefatos.",
                props("projeto", s(proj), "id", i("Id do build.")), null, "id"));
        return t;
    }

    private record Prop(String type, String desc, Map<String, Object> items) {
        Prop(String type, String desc) { this(type, desc, null); }
    }

    private static final String EXTRAS_DESC = "Campos extras: objeto com reference name ou nome amigável → valor. "
            + "Ex.: {\"Microsoft.VSTS.Scheduling.RemainingWork\": 8, \"Activity\": \"Development\"}. O valor é validado pelo tipo do campo.";
    static final int MAX_BATCH = 50;
    static final long CACHE_TTL_MS = 3_600_000L;

    private static Prop s(String d) { return new Prop("string", d); }
    private static Prop i(String d) { return new Prop("integer", d); }
    private static Prop b(String d) { return new Prop("boolean", d); }
    private static Prop o(String d) { return new Prop("object", d); }
    private static Prop arr(String d) { return new Prop("array", d, Map.of("type", "object")); }

    private static Map<String, Prop> props(Object... kv) {
        Map<String, Prop> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) m.put((String) kv[k], (Prop) kv[k + 1]);
        return m;
    }

    private static Map<String, Prop> limitProps() {
        return props("limite", i("Até quantos resultados (padrão 50, máximo 200)."),
                "pular", i("Quantos pular, para carregar mais (use o 'proximo_pular' da resposta anterior)."));
    }

    private static McpClient.RemoteTool read(String name, String desc, Map<String, Prop> p, Map<String, Prop> extra, String... required) {
        return new McpClient.RemoteTool(name, desc, schema(p, extra, required), true, null);
    }

    private static McpClient.RemoteTool read(String name, String desc, Map<String, Prop> p, Map<String, Prop> extra) {
        return read(name, desc, p, extra, new String[0]);
    }

    /** Escrita: sem dicas (readOnly/destructive nulos) => "Perguntar antes" por padrão (REGRAS.md 12.4). */
    private static McpClient.RemoteTool write(String name, String desc, Map<String, Prop> p, String... required) {
        return new McpClient.RemoteTool(name, desc, schema(p, null, required), null, null);
    }

    private static Map<String, Object> schema(Map<String, Prop> p, Map<String, Prop> extra, String... required) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (Map<String, Prop> src : java.util.Arrays.asList(p, extra)) {
            if (src == null) continue;
            src.forEach((k, v) -> {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("type", v.type());
                pm.put("description", v.desc());
                if (v.items() != null) pm.put("items", v.items());
                props.put(k, pm);
            });
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "object");
        out.put("properties", props);
        if (required.length > 0) out.put("required", List.of(required));
        out.put("additionalProperties", false);
        return out;
    }

    // ---------- execução ----------

    /** Testa a conexão: lista os projetos. */
    public List<String> testarConexao() throws IOException {
        List<String> names = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(api.get(SC_PROJECTS, "/_apis/projects?$top=200&" + API).get("value"))) {
            names.add(str(map(o).get("name")));
        }
        return names;
    }

    public McpClient.CallResult call(String tool, Map<String, Object> args) throws IOException {
        Map<String, Object> a = args == null ? Map.of() : args;
        Object out = switch (tool) {
            case "tipos_work_item" -> tiposWorkItem(a);
            case "campos_work_item" -> camposWorkItem(a);
            case "criar_work_items_lote" -> criarLote(a);
            case "listar_projetos" -> listarProjetos(a);
            case "listar_work_items" -> listarWorkItems(a);
            case "ver_work_item" -> verWorkItem(a);
            case "criar_work_item" -> criarWorkItem(a);
            case "atualizar_work_item" -> atualizarWorkItem(a);
            case "comentar_work_item" -> comentarWorkItem(a);
            case "listar_iteracoes" -> listarIteracoes(a);
            case "listar_repositorios" -> listarRepositorios(a);
            case "listar_branches" -> listarBranches(a);
            case "listar_commits" -> listarCommits(a);
            case "listar_pull_requests" -> listarPullRequests(a);
            case "ver_pull_request" -> verPullRequest(a);
            case "listar_pipelines" -> listarPipelines(a);
            case "listar_execucoes" -> listarExecucoes(a);
            case "ultimo_build" -> ultimoBuild(a);
            case "resumo_ultimos_builds" -> resumoUltimosBuilds(a);
            case "ver_build" -> verBuild(a);
            default -> throw new BusinessException("Ferramenta desconhecida: " + tool);
        };
        if (out instanceof Flagged f) return new McpClient.CallResult(MiniJson.stringify(f.value()), f.error());
        return new McpClient.CallResult(out instanceof String str ? str : MiniJson.stringify(out), false);
    }

    /** Resultado que o chamador deve tratar como erro (ex.: lote com itens que falharam). */
    private record Flagged(Object value, boolean error) {}

    // ---------- Boards ----------

    private Object listarProjetos(Map<String, Object> a) throws IOException {
        int limit = limit(a), skip = skip(a);
        List<Object> items = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(api.get(SC_PROJECTS, "/_apis/projects?$top=" + limit + "&$skip=" + skip + "&" + API).get("value"))) {
            Map<String, Object> p = map(o);
            items.add(row("nome", p.get("name"), "descricao", p.get("description"), "estado", p.get("state"),
                    "visibilidade", p.get("visibility"), "link", api.org() + "/" + AzureDevOpsApi.seg(str(p.get("name")))));
        }
        return page(items, skip, limit, items.size() >= limit);
    }

    private static final String WI_FIELDS = "System.Id,System.WorkItemType,System.Title,System.State,System.AssignedTo,"
            + "Microsoft.VSTS.Common.Priority,System.IterationPath,System.AreaPath,System.Tags,System.TeamProject,System.ChangedDate";

    private Object listarWorkItems(Map<String, Object> a) throws IOException {
        int limit = limit(a), skip = skip(a);
        String project = projOpt(a);
        List<String> w = new ArrayList<>();
        if (project != null) w.add("[System.TeamProject] = " + lit(project));
        if (has(a, "tipo")) w.add("[System.WorkItemType] = " + lit(str(a.get("tipo"))));
        if (has(a, "estado")) w.add("[System.State] = " + lit(str(a.get("estado"))));
        if (has(a, "responsavel")) {
            String r = str(a.get("responsavel")).trim();
            String low = r.toLowerCase(Locale.ROOT);
            if (low.equals("eu") || low.equals("@me") || low.equals("me")) w.add("[System.AssignedTo] = @Me");
            else if (low.equals("ninguem") || low.equals("ninguém") || low.equals("nenhum")) w.add("[System.AssignedTo] = ''");
            else w.add("[System.AssignedTo] = " + lit(r));
        }
        if (has(a, "iteracao")) w.add("[System.IterationPath] UNDER " + lit(str(a.get("iteracao"))));
        if (has(a, "area")) w.add("[System.AreaPath] UNDER " + lit(str(a.get("area"))));
        if (has(a, "texto")) w.add("[System.Title] CONTAINS " + lit(str(a.get("texto"))));
        String wiql = "SELECT [System.Id] FROM WorkItems" + (w.isEmpty() ? "" : " WHERE " + String.join(" AND ", w))
                + " ORDER BY [System.ChangedDate] DESC";
        String base = project == null ? "" : "/" + AzureDevOpsApi.seg(project);
        Map<String, Object> r = api.send("POST", SC_WI_READ, base + "/_apis/wit/wiql?$top=" + (skip + limit) + "&" + API,
                "application/json", MiniJson.stringify(Map.of("query", wiql)));
        List<Long> ids = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("workItems"))) ids.add(num(map(o).get("id")));
        int raw = ids.size();
        ids = ids.subList(Math.min(skip, ids.size()), ids.size());
        return page(workItems(ids), skip, limit, raw >= skip + limit);
    }

    private List<Object> workItems(List<Long> ids) throws IOException {
        Map<Long, Object> byId = new LinkedHashMap<>();
        for (int k = 0; k < ids.size(); k += 200) {
            List<Long> chunk = ids.subList(k, Math.min(k + 200, ids.size()));
            Map<String, Object> r = api.send("POST", SC_WI_READ, "/_apis/wit/workitemsbatch?" + API, "application/json",
                    MiniJson.stringify(Map.of("ids", chunk, "fields", List.of(WI_FIELDS.split(",")))));
            for (Object o : AzureDevOpsApi.list(r.get("value"))) byId.put(num(map(o).get("id")), workItemRow(map(o)));
        }
        List<Object> out = new ArrayList<>();
        for (Long id : ids) if (byId.containsKey(id)) out.add(byId.get(id));
        return out;
    }

    private Map<String, Object> workItemRow(Map<String, Object> wi) {
        Map<String, Object> f = map(wi.get("fields"));
        String project = str(f.get("System.TeamProject"));
        long id = num(wi.get("id"));
        return row("id", id, "tipo", f.get("System.WorkItemType"), "titulo", f.get("System.Title"), "estado", f.get("System.State"),
                "responsavel", person(f.get("System.AssignedTo")), "prioridade", f.get("Microsoft.VSTS.Common.Priority"),
                "iteracao", f.get("System.IterationPath"), "area", f.get("System.AreaPath"), "tags", f.get("System.Tags"),
                "projeto", project, "alterado_em", f.get("System.ChangedDate"), "link", wiLink(project, id));
    }

    private String wiLink(String project, long id) {
        return api.org() + "/" + AzureDevOpsApi.seg(project) + "/_workitems/edit/" + id;
    }

    private Object verWorkItem(Map<String, Object> a) throws IOException {
        long id = reqId(a, "id");
        Map<String, Object> wi = api.get(SC_WI_READ, "/_apis/wit/workitems/" + id + "?$expand=relations&" + API);
        Map<String, Object> f = map(wi.get("fields"));
        Map<String, Object> out = workItemRow(wi);
        out.put("descricao", text(str(f.get("System.Description"))));
        String criterio = text(str(f.get("Microsoft.VSTS.Common.AcceptanceCriteria")));
        if (!criterio.isEmpty()) out.put("criterios_de_aceite", criterio);
        out.put("criado_em", f.get("System.CreatedDate"));
        out.put("criado_por", person(f.get("System.CreatedBy")));
        List<Object> links = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(wi.get("relations"))) {
            Map<String, Object> r = map(o);
            String url = str(r.get("url"));
            String name = str(map(r.get("attributes")).get("name"));
            String rel = str(r.get("rel"));
            String tipo = rel.equals("System.LinkTypes.Hierarchy-Reverse") ? "pai" : rel.equals("System.LinkTypes.Hierarchy-Forward") ? "filho"
                    : rel.equals("AttachedFile") ? "anexo" : name.isEmpty() ? rel : name;
            Map<String, Object> l = row("tipo", tipo, "url", url);
            String last = url.substring(url.lastIndexOf('/') + 1);
            if (url.contains("/workItems/") && last.matches("\\d{1,12}")) l.put("link", wiLink(str(f.get("System.TeamProject")), Long.parseLong(last)));
            links.add(l);
        }
        out.put("links", links);
        String project = str(f.get("System.TeamProject"));
        Map<String, Object> c = api.get(SC_WI_READ, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/workItems/" + id
                + "/comments?$top=10&order=desc&api-version=7.1-preview.4");
        List<Object> comments = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(c.get("comments"))) {
            Map<String, Object> m = map(o);
            comments.add(row("autor", person(m.get("createdBy")), "data", m.get("createdDate"), "texto", text(str(m.get("text")))));
        }
        out.put("comentarios_recentes", comments);
        return out;
    }

    // ---------- campos, validação e criação de work items ----------

    /** Campo de um tipo de work item no projeto. */
    record FieldDef(String ref, String name, boolean required, String type, Object defaultValue, List<String> allowed, String help) {}

    private record Meta(List<FieldDef> fields, long expires) {}

    /** Cache por organização+PAT+projeto+tipo (1 h): evita consultar os campos a cada criação. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Meta> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    static void clearCache() { CACHE.clear(); PATHS.clear(); }

    /** Campos que o Azure DevOps preenche sozinho (ou que já vêm de parâmetros próprios): nunca cobrados como "faltando". */
    private static final java.util.Set<String> AUTO_FIELDS = java.util.Set.of("system.id", "system.rev", "system.state", "system.reason",
            "system.workitemtype", "system.teamproject", "system.areapath", "system.iterationpath", "system.createddate", "system.createdby",
            "system.changeddate", "system.changedby", "system.title",
            // ids numéricos derivados dos caminhos de área/iteração: o Azure DevOps preenche sozinho
            "system.areaid", "system.iterationid", "system.arealevel1", "system.arealevel2", "system.arealevel3", "system.arealevel4",
            "system.arealevel5", "system.arealevel6", "system.arealevel7", "system.iterationlevel1", "system.iterationlevel2",
            "system.iterationlevel3", "system.iterationlevel4", "system.iterationlevel5", "system.iterationlevel6", "system.iterationlevel7",
            "system.nodename", "system.authorizedas", "system.watermark", "system.authorizeddate", "system.persona");

    /** Um campo com problema, para a mensagem e para o formato estruturado. */
    record Issue(String ref, String name, String problem, String type, List<String> allowed) {}

    /** Erro com a lista completa de campos com problema (nada é enviado ao Azure DevOps nem pedido ao dono). */
    static class FieldsException extends BusinessException {
        private final List<Issue> issues;

        FieldsException(String message, List<Issue> issues) {
            super(message);
            this.issues = issues;
        }

        List<Issue> issues() { return issues; }
    }

    private List<FieldDef> fields(String project, String tipo, String area) throws IOException {
        String key = api.cacheScope() + "|" + project.toLowerCase(Locale.ROOT) + "|" + tipo.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        Meta m = CACHE.get(key);
        if (m != null && m.expires() > now) return m.fields();
        Map<String, Object> r;
        try {
            r = api.get(area, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/workitemtypes/" + AzureDevOpsApi.seg(tipo) + "/fields?$expand=all&" + API);
        } catch (BusinessException e) {
            if (e.status() == HttpStatus.NOT_FOUND) {
                throw new BusinessException("Projeto ou tipo de work item não encontrado ('" + project + "' / '" + tipo
                        + "'). Use tipos_work_item para ver os tipos do projeto.");
            }
            throw e;
        }
        Map<String, String> types = fieldTypes(project, area);
        List<FieldDef> out = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> f = map(o);
            String ref = str(f.get("referenceName"));
            if (ref.isEmpty()) continue;
            List<String> allowed = new ArrayList<>();
            for (Object v : AzureDevOpsApi.list(f.get("allowedValues"))) allowed.add(str(v));
            Object def = f.get("defaultValue");
            if (def != null && str(def).isBlank()) def = null;
            String type = !str(f.get("type")).isEmpty() ? str(f.get("type")) : types.get(ref.toLowerCase(Locale.ROOT));
            out.add(new FieldDef(ref, str(f.get("name")), Boolean.TRUE.equals(f.get("alwaysRequired")), type, def, allowed,
                    text(str(f.get("helpText")))));
        }
        if (CACHE.size() > 500) CACHE.clear();
        CACHE.put(key, new Meta(out, now + CACHE_TTL_MS));
        return out;
    }

    /** Tipo de dado de cada campo do projeto (a lista por tipo de work item não traz o tipo). Melhor esforço. */
    private Map<String, String> fieldTypes(String project, String area) throws IOException {
        Map<String, String> out = new java.util.HashMap<>();
        try {
            for (Object o : AzureDevOpsApi.list(api.get(area, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/fields?" + API).get("value"))) {
                Map<String, Object> f = map(o);
                if (!str(f.get("referenceName")).isEmpty()) out.put(str(f.get("referenceName")).toLowerCase(Locale.ROOT), str(f.get("type")));
            }
        } catch (BusinessException e) {
            if (e.status() == HttpStatus.UNAUTHORIZED || e.status() == HttpStatus.TOO_MANY_REQUESTS) throw e;
        }
        return out;
    }

    private static String norm(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Reference name ou nome amigável → campo do tipo; null se não existir. */
    private static FieldDef resolve(List<FieldDef> defs, String key) {
        String k = key.trim();
        for (FieldDef d : defs) if (d.ref().equalsIgnoreCase(k)) return d;
        List<FieldDef> hit = new ArrayList<>();
        for (FieldDef d : defs) if (d.name().equalsIgnoreCase(k)) hit.add(d);
        if (hit.isEmpty()) {
            String n = norm(k);
            if (!n.isEmpty()) for (FieldDef d : defs) {
                String last = d.ref().substring(d.ref().lastIndexOf('.') + 1);
                if (norm(d.name()).equals(n) || norm(last).equals(n)) hit.add(d);
            }
        }
        return hit.isEmpty() ? null : hit.get(0);
    }

    private static boolean isNumeric(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        return t.equals("integer") || t.equals("double") || t.equals("picklistinteger") || t.equals("picklistdouble");
    }

    /** Valida e converte o valor pelo tipo do campo; registra o problema em 'issues' e devolve null se inválido. */
    private static Object coerce(FieldDef f, Object v, boolean allowBlank, List<Issue> issues) {
        String type = f.type() == null ? "" : f.type().toLowerCase(Locale.ROOT);
        if (v instanceof Map || v instanceof List) return bad(f, "o valor deve ser simples (número, texto, data ou verdadeiro/falso)", issues);
        if (v == null || String.valueOf(v).isBlank()) {
            if (allowBlank && !isNumeric(type) && !type.equals("datetime") && !type.equals("boolean")) return "";
            return bad(f, "valor vazio", issues);
        }
        String txt = String.valueOf(v).trim();
        Object out;
        switch (type) {
            case "integer", "picklistinteger" -> {
                try {
                    java.math.BigDecimal d = new java.math.BigDecimal(txt.replace(',', '.'));
                    out = d.setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact();
                } catch (ArithmeticException | NumberFormatException e) {
                    return bad(f, "esperado número inteiro, recebido '" + ToolPolicy.summarize(txt, 40) + "'", issues);
                }
            }
            case "double", "picklistdouble" -> {
                try {
                    out = new java.math.BigDecimal(txt.replace(',', '.')).doubleValue();
                } catch (NumberFormatException e) {
                    return bad(f, "esperado número, recebido '" + ToolPolicy.summarize(txt, 40) + "'", issues);
                }
            }
            case "boolean" -> {
                String l = txt.toLowerCase(Locale.ROOT);
                if (l.equals("true") || l.equals("sim")) out = Boolean.TRUE;
                else if (l.equals("false") || l.equals("não") || l.equals("nao")) out = Boolean.FALSE;
                else return bad(f, "esperado verdadeiro/falso, recebido '" + ToolPolicy.summarize(txt, 40) + "'", issues);
            }
            case "datetime" -> {
                out = isoDate(txt);
                if (out == null) return bad(f, "esperada data ISO (2025-01-31 ou 2025-01-31T10:00:00Z), recebido '" + ToolPolicy.summarize(txt, 40) + "'", issues);
            }
            case "html" -> out = html(txt);
            case "" -> out = v instanceof Number || v instanceof Boolean ? v : txt;
            default -> out = txt;
        }
        if (!f.allowed().isEmpty() && !type.equals("identity") && !type.equals("html")) {
            String match = null;
            for (String a : f.allowed()) {
                boolean same;
                if (isNumeric(type)) {
                    try {
                        same = new java.math.BigDecimal(a.trim().replace(',', '.')).compareTo(new java.math.BigDecimal(String.valueOf(out))) == 0;
                    } catch (NumberFormatException e) {
                        same = a.equalsIgnoreCase(txt);
                    }
                } else same = a.equalsIgnoreCase(txt);
                if (same) { match = a; break; }
            }
            if (match == null) return bad(f, "valor '" + ToolPolicy.summarize(txt, 40) + "' fora da lista permitida", issues);
            if (!isNumeric(type)) out = match;
        }
        return out;
    }

    static final java.time.ZoneId SP = java.time.ZoneId.of("America/Sao_Paulo");

    /** Data/hora para o Azure DevOps. AAAA-MM-DD e data-hora sem fuso valem em America/Sao_Paulo; com fuso (Z, -03:00) é respeitado. */
    static String isoDate(String t) {
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME;
        try { return java.time.OffsetDateTime.parse(t).format(f); } catch (java.time.DateTimeException ignored) { /* próximo formato */ }
        try { return java.time.LocalDateTime.parse(t).atZone(SP).toOffsetDateTime().format(f); } catch (java.time.DateTimeException ignored) { /* próximo formato */ }
        try { return java.time.LocalDate.parse(t).atStartOfDay(SP).toOffsetDateTime().format(f); } catch (java.time.DateTimeException ignored) { /* inválida */ }
        return null;
    }

    private static Object bad(FieldDef f, String problem, List<Issue> issues) {
        issues.add(new Issue(f.ref(), f.name(), problem, f.type(), f.allowed()));
        return null;
    }

    /** Lê campos_extras (objeto, ou texto JSON de um objeto). */
    private static Map<String, Object> extras(Map<String, Object> a) {
        Object v = a.get("campos_extras");
        if (v == null || (v instanceof String s0 && s0.isBlank())) return Map.of();
        if (v instanceof String s1) {
            try {
                v = MiniJson.parse(s1);
            } catch (IllegalArgumentException e) {
                throw new BusinessException("'campos_extras' deve ser um objeto (reference name → valor).");
            }
        }
        if (!(v instanceof Map<?, ?> m)) throw new BusinessException("'campos_extras' deve ser um objeto (reference name → valor).");
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, x) -> out.put(String.valueOf(k), x));
        return out;
    }

    /** Aplica campos_extras sobre 'fields' (reference name → valor já convertido); problemas vão para 'issues'. */
    private static void applyExtras(Map<String, Object> extras, List<FieldDef> defs, boolean allowBlank, Map<String, Object> fields, List<Issue> issues) {
        for (Map.Entry<String, Object> e : extras.entrySet()) {
            String key = e.getKey() == null ? "" : e.getKey().trim();
            if (key.isEmpty()) continue;
            FieldDef d = resolve(defs, key);
            if (d == null) {
                if (defs.isEmpty() && key.contains(".")) { // sem metadados do tipo: segue o reference name como veio
                    fields.put(key, e.getValue());
                    continue;
                }
                issues.add(new Issue(key.contains(".") ? key : "", key, "campo não existe neste tipo" + similar(defs, key), null, List.of()));
                continue;
            }
            Object v = coerce(d, e.getValue(), allowBlank, issues);
            if (v != null) fields.put(d.ref(), v);
        }
    }

    private static String similar(List<FieldDef> defs, String key) {
        String n = norm(key);
        List<String> s = new ArrayList<>();
        for (FieldDef d : defs) {
            if (n.length() >= 3 && (norm(d.name()).contains(n) || norm(d.ref()).contains(n) || n.contains(norm(d.name())))) s.add(d.name() + " (" + d.ref() + ")");
            if (s.size() >= 5) break;
        }
        return s.isEmpty() ? ". Veja campos_work_item" : ". Parecidos: " + String.join("; ", s);
    }

    private static String describe(List<Issue> issues, String header) {
        StringBuilder sb = new StringBuilder(header);
        int n = 0;
        for (Issue i : issues) {
            sb.append("\n").append(++n).append(") ").append(i.name().isEmpty() ? i.ref() : i.name());
            if (!i.ref().isEmpty() && !i.ref().equals(i.name())) sb.append(" (").append(i.ref()).append(')');
            if (i.type() != null && !i.type().isEmpty()) sb.append(" [").append(i.type()).append(']');
            sb.append(": ").append(i.problem());
            if (!i.allowed().isEmpty()) sb.append(". Valores permitidos: ").append(String.join(", ", i.allowed().stream().limit(30).toList()));
        }
        return sb.toString();
    }

    private static List<Object> issueRows(List<Issue> issues) {
        List<Object> out = new ArrayList<>();
        for (Issue i : issues) {
            out.add(row("referencia", i.ref().isEmpty() ? null : i.ref(), "nome", i.name().isEmpty() ? null : i.name(), "problema", i.problem(),
                    "tipo", i.type(), "valores_permitidos", i.allowed().isEmpty() ? null : i.allowed()));
        }
        return out;
    }

    private static FieldsException fieldsError(String header, List<Issue> issues) {
        String text = describe(issues, header) + "\nCorrija e envie de novo (campos_extras aceita reference name ou nome amigável; campos_work_item lista os campos do tipo). "
                + "Detalhes: " + MiniJson.stringify(row("erro", "campos_invalidos", "campos", issueRows(issues)));
        return new FieldsException(text, issues);
    }

    private record Plan(String project, String tipo, String titulo, Map<String, Object> fields, Long pai, List<String> notas) {}

    /** Monta e valida a criação (campos informados + obrigatórios do tipo). Não envia nada. Lança com TODOS os problemas. */
    private Plan plan(String project, Map<String, Object> a) throws IOException {
        String tipo = req(a, "tipo"), titulo = req(a, "titulo");
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("System.Title", titulo);
        if (has(a, "descricao")) f.put("System.Description", html(str(a.get("descricao"))));
        if (has(a, "responsavel")) f.put("System.AssignedTo", str(a.get("responsavel")));
        if (has(a, "area")) f.put("System.AreaPath", str(a.get("area")));
        if (has(a, "iteracao")) f.put("System.IterationPath", str(a.get("iteracao")));
        if (a.get("prioridade") != null) f.put("Microsoft.VSTS.Common.Priority", priority(a.get("prioridade")));
        if (has(a, "tags")) f.put("System.Tags", str(a.get("tags")));
        Long pai = a.get("pai") != null ? reqId(a, "pai") : null;
        Map<String, Object> ex = extras(a);
        List<FieldDef> defs = fields(project, tipo, SC_WI_WRITE);
        List<Issue> issues = new ArrayList<>();
        List<String> notas = new ArrayList<>();
        checkPath(project, "areas", "System.AreaPath", "área", f, issues);
        checkPath(project, "iterations", "System.IterationPath", "iteração", f, issues);
        if (!f.containsKey("System.AreaPath")) {
            f.put("System.AreaPath", project);
            notas.add("Área não informada: usei a área raiz do projeto (" + project + ").");
        }
        if (!f.containsKey("System.IterationPath")) {
            String cur = currentIteration(project);
            if (cur != null) {
                f.put("System.IterationPath", cur);
                notas.add("Iteração não informada: usei a iteração atual do time padrão (" + cur + ").");
            } else {
                notas.add("Iteração não informada: o Azure DevOps usa a iteração raiz do projeto.");
            }
        }
        applyExtras(ex, defs, false, f, issues);
        java.util.Set<String> given = new java.util.HashSet<>();
        for (String k : f.keySet()) given.add(k.toLowerCase(Locale.ROOT));
        for (FieldDef d : defs) {
            String r = d.ref().toLowerCase(Locale.ROOT);
            if (d.required() && !AUTO_FIELDS.contains(r) && d.defaultValue() == null && !given.contains(r)) {
                issues.add(new Issue(d.ref(), d.name(), "obrigatório e não informado", d.type(), d.allowed()));
            }
        }
        if (!issues.isEmpty()) throw fieldsError("Não criei o " + tipo + " '" + ToolPolicy.summarize(titulo, 60) + "' no projeto " + project
                + ": " + issues.size() + " campo(s) com problema.", issues);
        return new Plan(project, tipo, titulo, f, pai, notas);
    }

    // ---------- caminhos de área/iteração ----------

    private static final java.util.concurrent.ConcurrentHashMap<String, List<String>> PATHS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Caminhos válidos (formato do work item: "Projeto\\Sub") de áreas ou iterações; vazio se não deu para consultar. */
    private List<String> nodePaths(String project, String group) throws IOException {
        String key = api.cacheScope() + "|" + project.toLowerCase(Locale.ROOT) + "|" + group;
        List<String> hit = PATHS.get(key);
        if (hit != null) return hit;
        List<String> out = new ArrayList<>();
        try {
            Map<String, Object> r = api.get(SC_WI_READ, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/classificationnodes/" + group + "?$depth=10&" + API);
            if (!str(r.get("name")).isEmpty()) collect(r, "", out);
        } catch (BusinessException e) {
            if (e.status() == HttpStatus.UNAUTHORIZED || e.status() == HttpStatus.TOO_MANY_REQUESTS) throw e;
            return out; // melhor esforço: sem lista, o Azure DevOps valida na criação
        }
        if (PATHS.size() > 500) PATHS.clear();
        if (!out.isEmpty()) PATHS.put(key, out);
        return out;
    }

    private static void collect(Map<String, Object> node, String prefix, List<String> out) {
        String path = prefix.isEmpty() ? str(node.get("name")) : prefix + "\\" + str(node.get("name"));
        out.add(path);
        for (Object c : AzureDevOpsApi.list(node.get("children"))) collect(map(c), path, out);
    }

    /** Se área/iteração foi informada, confere o caminho (e usa a grafia correta); se não existe, lista os válidos. */
    private void checkPath(String project, String group, String ref, String label, Map<String, Object> f, List<Issue> issues) throws IOException {
        if (!f.containsKey(ref)) return;
        String given = str(f.get(ref)).trim().replace('/', '\\');
        while (given.startsWith("\\")) given = given.substring(1);
        List<String> valid = nodePaths(project, group);
        if (valid.isEmpty()) return;
        for (String v : valid) {
            if (v.equalsIgnoreCase(given)) { f.put(ref, v); return; }
        }
        issues.add(new Issue(ref, label.substring(0, 1).toUpperCase(Locale.ROOT) + label.substring(1), "caminho '" + ToolPolicy.summarize(given, 80)
                + "' não existe no projeto " + project, "treePath", valid));
    }

    /** Iteração atual do time padrão ("<projeto> Team"); null se não houver ou não der para consultar. */
    private String currentIteration(String project) throws IOException {
        try {
            Map<String, Object> r = api.get(SC_WI_READ, "/" + AzureDevOpsApi.seg(project) + "/" + AzureDevOpsApi.seg(project + " Team")
                    + "/_apis/work/teamsettings/iterations?$timeframe=current&" + API);
            for (Object o : AzureDevOpsApi.list(r.get("value"))) {
                String path = str(map(o).get("path"));
                if (!path.isEmpty()) return path;
            }
        } catch (BusinessException e) {
            if (e.status() == HttpStatus.UNAUTHORIZED || e.status() == HttpStatus.TOO_MANY_REQUESTS) throw e;
        }
        return null;
    }

    private Map<String, Object> send(Plan p, boolean validateOnly) throws IOException {
        List<Object> ops = new ArrayList<>();
        p.fields().forEach((k, v) -> ops.add(op(k, v)));
        if (p.pai() != null) {
            Map<String, Object> rel = new LinkedHashMap<>();
            rel.put("rel", "System.LinkTypes.Hierarchy-Reverse");
            rel.put("url", api.org() + "/_apis/wit/workItems/" + p.pai());
            ops.add(Map.of("op", "add", "path", "/relations/-", "value", rel));
        }
        try {
            return api.send("POST", SC_WI_WRITE, "/" + AzureDevOpsApi.seg(p.project()) + "/_apis/wit/workitems/$"
                    + AzureDevOpsApi.seg(p.tipo()) + "?" + (validateOnly ? "validateOnly=true&" : "") + API, "application/json-patch+json", MiniJson.stringify(ops));
        } catch (AzureDevOpsApi.ValidationFailure v) {
            throw explain(v, p.project(), p.tipo());
        }
    }

    /** 400 de regras do Azure DevOps → todos os campos que a API informou, com nome, tipo e valores permitidos. */
    private FieldsException explain(AzureDevOpsApi.ValidationFailure v, String project, String tipo) {
        List<FieldDef> defs = List.of();
        if (project != null && tipo != null) {
            try {
                defs = fields(project, tipo, SC_WI_READ);
            } catch (IOException | BusinessException ignored) {
                // sem metadados: segue só com o que a API disse
            }
        }
        List<Issue> issues = new ArrayList<>();
        for (AzureDevOpsApi.RuleError e : v.errors()) {
            FieldDef d = !e.reference().isEmpty() ? resolve(defs, e.reference()) : resolve(defs, e.name());
            String ref = d != null ? d.ref() : e.reference();
            String name = d != null ? d.name() : e.name();
            String problem = ruleProblem(e.flags(), e.message());
            issues.add(new Issue(ref, name, problem, d == null ? null : d.type(), d == null ? List.of() : d.allowed()));
        }
        String header = "O Azure DevOps recusou o work item (validação): " + (issues.isEmpty() ? v.apiMessage() : issues.size() + " campo(s) com problema.");
        if (issues.isEmpty()) return new FieldsException(header, issues);
        FieldsException e = fieldsError(header, issues);
        if (v.apiMessage().toLowerCase(Locale.ROOT).contains("additional error")) {
            return new FieldsException(e.getMessage() + " Obs.: o Azure DevOps avisou de outros erros que não detalhou; "
                    + "corrija estes e repita com validar_apenas=true.", issues);
        }
        return e;
    }

    private static String ruleProblem(String flags, String message) {
        String f = flags == null ? "" : flags;
        List<String> p = new ArrayList<>();
        if (f.contains("Required") || f.contains("InvalidEmpty")) p.add("obrigatório e vazio");
        if (f.contains("InvalidListValue")) p.add("valor fora da lista permitida");
        if (f.contains("InvalidType") || f.contains("InvalidFormat")) p.add("valor com tipo/formato inválido");
        if (f.contains("InvalidNotEmpty")) p.add("deve ficar vazio");
        if (f.contains("ReadOnly")) p.add("campo somente leitura");
        if (f.contains("InvalidPath")) p.add("caminho inválido");
        if (p.isEmpty()) p.add(!message.isEmpty() ? message : f.isEmpty() ? "regra violada" : "regra violada (" + f + ")");
        return String.join("; ", p);
    }

    private static boolean bool(Map<String, Object> a, String k) {
        return Boolean.TRUE.equals(a.get(k)) || "true".equalsIgnoreCase(str(a.get(k)).trim());
    }

    private Object criarWorkItem(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        Plan p = plan(project, a);
        boolean only = bool(a, "validar_apenas");
        Map<String, Object> wi = send(p, only);
        if (only) return validated(p);
        Map<String, Object> out = row("criado", true, "work_item", workItemRow(wi));
        if (!p.notas().isEmpty()) out.put("avisos", p.notas());
        return out;
    }

    private static Map<String, Object> validated(Plan p) {
        return row("validado", true, "criado", false, "mensagem", "Os dados são aceitos pelo Azure DevOps. Nada foi criado (validar_apenas).",
                "projeto", p.project(), "tipo", p.tipo(), "titulo", p.titulo(), "campos_enviados", new ArrayList<>(p.fields().keySet()));
    }

    /** Valida antes de pedir a aprovação (chamado pelo gateway). Lança com todos os problemas; devolve true se não precisa de aprovação (validar_apenas). */
    public boolean preflight(String tool, Map<String, Object> args) throws IOException {
        Map<String, Object> a = args == null ? Map.of() : args;
        switch (tool) {
            case "criar_work_item" -> {
                plan(projReq(a), a);
                return bool(a, "validar_apenas");
            }
            case "criar_work_items_lote" -> {
                planItems(projReq(a), a);
                return bool(a, "validar_apenas");
            }
            default -> {
                return false;
            }
        }
    }

    // ---------- lote ----------

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> itens(Map<String, Object> a) {
        Object v = a.get("itens");
        if (v instanceof String s) {
            try {
                v = MiniJson.parse(s);
            } catch (IllegalArgumentException e) {
                throw new BusinessException("'itens' deve ser uma lista de objetos.");
            }
        }
        if (!(v instanceof List<?> l) || l.isEmpty()) throw new BusinessException("Informe 'itens': uma lista com 1 a " + MAX_BATCH + " work items.");
        if (l.size() > MAX_BATCH) throw new BusinessException("O lote aceita no máximo " + MAX_BATCH + " itens (recebi " + l.size() + "). Divida em mais de um lote.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (int k = 0; k < l.size(); k++) {
            if (!(l.get(k) instanceof Map<?, ?> m)) throw new BusinessException("O item " + (k + 1) + " de 'itens' deve ser um objeto.");
            out.add((Map<String, Object>) m);
        }
        return out;
    }

    /** Valida TODOS os itens; se algum tiver problema, lança um erro único listando item por item. */
    private List<Plan> planItems(String project, Map<String, Object> a) throws IOException {
        List<Map<String, Object>> its = itens(a);
        List<Plan> plans = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        List<Object> json = new ArrayList<>();
        int bad = 0;
        for (int k = 0; k < its.size(); k++) {
            try {
                plans.add(plan(project, its.get(k)));
            } catch (FieldsException e) {
                bad++;
                String t = ToolPolicy.summarize(str(its.get(k).get("titulo")), 60);
                sb.append("\nItem ").append(k + 1).append(" ('").append(t).append("'):").append(describe(e.issues(), "").replace("\n", "\n  "));
                json.add(row("indice", k + 1, "titulo", t, "campos", issueRows(e.issues())));
            } catch (BusinessException e) {
                if (e.status() != HttpStatus.BAD_REQUEST) throw e;
                bad++;
                sb.append("\nItem ").append(k + 1).append(": ").append(e.getMessage());
                json.add(row("indice", k + 1, "problema", e.getMessage()));
            }
        }
        if (bad > 0) {
            throw new BusinessException("Não criei nenhum item: " + bad + " de " + its.size() + " com problema (nada foi enviado nem pedido ao dono)." + sb
                    + "\nCorrija os itens e envie o lote inteiro de novo. Detalhes: " + MiniJson.stringify(row("erro", "itens_invalidos", "itens", json)));
        }
        return plans;
    }

    private Object criarLote(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        boolean only = bool(a, "validar_apenas");
        List<Plan> plans = planItems(project, a);
        List<Object> rows = new ArrayList<>();
        int ok = 0, fail = 0, skipped = 0;
        String stop = null;
        for (int k = 0; k < plans.size(); k++) {
            Plan p = plans.get(k);
            if (stop != null) {
                skipped++;
                rows.add(row("indice", k + 1, "titulo", p.titulo(), "criado", false, "erro", "não executado: " + stop));
                continue;
            }
            try {
                Map<String, Object> wi = send(p, only);
                ok++;
                if (only) rows.add(row("indice", k + 1, "titulo", p.titulo(), "validado", true));
                else {
                    Map<String, Object> r = workItemRow(wi);
                    rows.add(row("indice", k + 1, "titulo", p.titulo(), "criado", true, "id", r.get("id"), "link", r.get("link")));
                }
            } catch (FieldsException e) {
                fail++;
                rows.add(row("indice", k + 1, "titulo", p.titulo(), "criado", false, "erro", ToolPolicy.summarize(e.getMessage().replaceAll("Detalhes: .*$", ""), 900),
                        "campos_com_problema", issueRows(e.issues())));
            } catch (BusinessException e) {
                fail++;
                HttpStatus st = e.status();
                if (st == HttpStatus.UNAUTHORIZED || st == HttpStatus.FORBIDDEN || st == HttpStatus.TOO_MANY_REQUESTS) {
                    stop = st == HttpStatus.TOO_MANY_REQUESTS ? "limite de requisições do Azure DevOps (tente os restantes mais tarde)" : "o PAT foi recusado";
                }
                rows.add(row("indice", k + 1, "titulo", p.titulo(), "criado", false, "erro", ToolPolicy.summarize(api.scrub(e.getMessage()), 600)));
            } catch (IOException e) {
                fail++;
                rows.add(row("indice", k + 1, "titulo", p.titulo(), "criado", false, "erro", ToolPolicy.summarize(api.scrub(String.valueOf(e.getMessage())), 300)));
            }
        }
        Map<String, Object> out = row(only ? "validados" : "criados", ok, "falhas", fail, "nao_executados", skipped, "total", plans.size(), "itens", rows);
        if (only) out.put("mensagem", "Nada foi criado (validar_apenas).");
        java.util.Set<String> avisos = new java.util.LinkedHashSet<>();
        for (Plan p : plans) avisos.addAll(p.notas());
        if (!avisos.isEmpty()) out.put("avisos", new ArrayList<>(avisos));
        return new Flagged(out, fail + skipped > 0);
    }

    // ---------- descoberta de campos e tipos ----------

    private Object tiposWorkItem(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        Map<String, Object> r = api.get(SC_WI_READ, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/workitemtypes?" + API);
        List<Object> items = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> t = map(o);
            items.add(row("nome", t.get("name"), "referencia", t.get("referenceName"), "descricao", ToolPolicy.summarize(str(t.get("description")), 200),
                    "desabilitado", Boolean.TRUE.equals(t.get("isDisabled")) ? Boolean.TRUE : null));
        }
        return row("projeto", project, "total", items.size(), "tipos", items);
    }

    private Object camposWorkItem(Map<String, Object> a) throws IOException {
        String project = projReq(a), tipo = req(a, "tipo");
        boolean onlyReq = bool(a, "somente_obrigatorios");
        List<FieldDef> defs = fields(project, tipo, SC_WI_READ);
        List<Object> rows = new ArrayList<>();
        List<String> informar = new ArrayList<>();
        List<FieldDef> ordered = new ArrayList<>(defs);
        ordered.sort(Comparator.comparing((FieldDef d) -> !d.required()).thenComparing(d -> d.name().toLowerCase(Locale.ROOT)));
        for (FieldDef d : ordered) {
            boolean auto = AUTO_FIELDS.contains(d.ref().toLowerCase(Locale.ROOT)) || d.defaultValue() != null;
            if (d.required() && !auto) informar.add(d.ref());
            if (onlyReq && !d.required()) continue;
            rows.add(row("referencia", d.ref(), "nome", d.name(), "obrigatorio", d.required(), "tipo", d.type(), "valor_padrao", d.defaultValue(),
                    "valores_permitidos", d.allowed().isEmpty() ? null : d.allowed(), "ajuda", d.help().isEmpty() ? null : ToolPolicy.summarize(d.help(), 150)));
        }
        return row("projeto", project, "tipo", tipo, "total", rows.size(), "informar_na_criacao", informar,
                "observacao", "informar_na_criacao = obrigatórios sem valor padrão; envie-os em campos_extras (reference name ou nome amigável). Dados em cache por até 1 h.",
                "campos", rows);
    }

    private Object atualizarWorkItem(Map<String, Object> a) throws IOException {
        long id = reqId(a, "id");
        Map<String, Object> f = new LinkedHashMap<>();
        if (a.get("estado") != null) f.put("System.State", str(a.get("estado")));
        if (a.get("responsavel") != null) f.put("System.AssignedTo", str(a.get("responsavel")));
        if (has(a, "titulo")) f.put("System.Title", str(a.get("titulo")));
        if (a.get("descricao") != null) f.put("System.Description", html(str(a.get("descricao"))));
        if (has(a, "iteracao")) f.put("System.IterationPath", str(a.get("iteracao")));
        if (a.get("prioridade") != null) f.put("Microsoft.VSTS.Common.Priority", priority(a.get("prioridade")));
        if (a.get("tags") != null) f.put("System.Tags", str(a.get("tags")));
        Map<String, Object> ex = extras(a);
        String project = null, tipo = null;
        if (!ex.isEmpty()) {
            Map<String, Object> cur = map(api.get(SC_WI_WRITE, "/_apis/wit/workitems/" + id + "?fields=System.TeamProject,System.WorkItemType&" + API).get("fields"));
            project = str(cur.get("System.TeamProject"));
            tipo = str(cur.get("System.WorkItemType"));
            List<Issue> issues = new ArrayList<>();
            applyExtras(ex, project.isEmpty() || tipo.isEmpty() ? List.of() : fields(project, tipo, SC_WI_WRITE), true, f, issues);
            if (!issues.isEmpty()) throw fieldsError("Não atualizei o work item #" + id + ": " + issues.size() + " campo(s) com problema.", issues);
        }
        if (f.isEmpty()) throw new BusinessException("Informe ao menos um campo para atualizar.");
        List<Object> ops = new ArrayList<>();
        f.forEach((k, v) -> ops.add(op(k, v)));
        Map<String, Object> wi;
        try {
            wi = api.send("PATCH", SC_WI_WRITE, "/_apis/wit/workitems/" + id + "?" + API, "application/json-patch+json", MiniJson.stringify(ops));
        } catch (AzureDevOpsApi.ValidationFailure v) {
            throw explain(v, project == null || project.isEmpty() ? null : project, tipo == null || tipo.isEmpty() ? null : tipo);
        }
        return row("atualizado", true, "work_item", workItemRow(wi));
    }

    private Object comentarWorkItem(Map<String, Object> a) throws IOException {
        long id = reqId(a, "id");
        String texto = req(a, "texto");
        String project = has(a, "projeto") ? str(a.get("projeto")).trim() : null;
        if (project == null) {
            Map<String, Object> wi = api.get(SC_WI_READ, "/_apis/wit/workitems/" + id + "?fields=System.TeamProject&" + API);
            project = str(map(wi.get("fields")).get("System.TeamProject"));
        }
        Map<String, Object> c = api.send("POST", SC_WI_WRITE, "/" + AzureDevOpsApi.seg(project) + "/_apis/wit/workItems/" + id
                + "/comments?api-version=7.1-preview.4", "application/json", MiniJson.stringify(Map.of("text", html(texto))));
        return row("comentado", true, "work_item", id, "comentario_id", c.get("id"), "link", wiLink(project, id));
    }

    private Object listarIteracoes(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        int limit = limit(a), skip = skip(a);
        String team = has(a, "equipe") ? str(a.get("equipe")).trim() : project + " Team";
        Map<String, Object> r = api.get(SC_WI_READ, "/" + AzureDevOpsApi.seg(project) + "/" + AzureDevOpsApi.seg(team)
                + "/_apis/work/teamsettings/iterations?" + API);
        List<Object> all = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> it = map(o);
            Map<String, Object> at = map(it.get("attributes"));
            String frame = str(at.get("timeFrame"));
            if (!frame.equals("current") && !frame.equals("future")) continue;
            all.add(row("nome", it.get("name"), "caminho", it.get("path"), "periodo", frame.equals("current") ? "atual" : "proxima",
                    "inicio", at.get("startDate"), "fim", at.get("finishDate"),
                    "link", api.org() + "/" + AzureDevOpsApi.seg(project) + "/_sprints"));
        }
        all.sort(Comparator.comparing(o -> str(map(o).get("inicio"))));
        return slice(all, skip, limit);
    }

    // ---------- Repos ----------

    private Object listarRepositorios(Map<String, Object> a) throws IOException {
        String project = projOpt(a);
        int limit = limit(a), skip = skip(a);
        Map<String, Object> r = api.get(SC_CODE, (project == null ? "" : "/" + AzureDevOpsApi.seg(project)) + "/_apis/git/repositories?" + API);
        List<Object> all = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> x = map(o);
            all.add(row("nome", x.get("name"), "id", x.get("id"), "projeto", map(x.get("project")).get("name"),
                    "branch_padrao", branch(str(x.get("defaultBranch"))), "link", x.get("webUrl"), "url_clone", x.get("remoteUrl"),
                    "desabilitado", x.get("isDisabled")));
        }
        return slice(all, skip, limit);
    }

    private Object listarBranches(Map<String, Object> a) throws IOException {
        String project = projReq(a), repo = req(a, "repositorio");
        int limit = limit(a), skip = skip(a);
        Map<String, Object> r = api.get(SC_CODE, "/" + AzureDevOpsApi.seg(project) + "/_apis/git/repositories/" + AzureDevOpsApi.seg(repo)
                + "/stats/branches?" + API);
        List<Object> all = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> x = map(o);
            Map<String, Object> c = map(x.get("commit"));
            String name = str(x.get("name"));
            all.add(row("branch", name, "commit", c.get("commitId"), "commit_curto", shortHash(c.get("commitId")),
                    "mensagem", firstLine(str(c.get("comment"))), "autor", map(c.get("author")).get("name"), "data", map(c.get("author")).get("date"),
                    "a_frente", x.get("aheadCount"), "atras", x.get("behindCount"),
                    "link_commit", commitLink(project, repo, str(c.get("commitId"))),
                    "link", api.org() + "/" + AzureDevOpsApi.seg(project) + "/_git/" + AzureDevOpsApi.seg(repo) + "?version=GB" + AzureDevOpsApi.seg(name)));
        }
        return slice(all, skip, limit);
    }

    private Object listarCommits(Map<String, Object> a) throws IOException {
        String project = projReq(a), repo = req(a, "repositorio");
        int limit = limit(a), skip = skip(a);
        StringBuilder q = new StringBuilder("?searchCriteria.$top=" + limit + "&searchCriteria.$skip=" + skip);
        if (has(a, "branch")) q.append("&searchCriteria.itemVersion.versionType=branch&searchCriteria.itemVersion.version=")
                .append(AzureDevOpsApi.q(branch(str(a.get("branch")).trim())));
        if (has(a, "autor")) q.append("&searchCriteria.author=").append(AzureDevOpsApi.q(str(a.get("autor")).trim()));
        if (has(a, "de")) q.append("&searchCriteria.fromDate=").append(AzureDevOpsApi.q(str(a.get("de")).trim()));
        if (has(a, "ate")) q.append("&searchCriteria.toDate=").append(AzureDevOpsApi.q(str(a.get("ate")).trim()));
        Map<String, Object> r = api.get(SC_CODE, "/" + AzureDevOpsApi.seg(project) + "/_apis/git/repositories/" + AzureDevOpsApi.seg(repo)
                + "/commits" + q + "&" + API);
        List<Object> items = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> c = map(o);
            Map<String, Object> au = map(c.get("author"));
            String hash = str(c.get("commitId"));
            items.add(row("hash", hash, "hash_curto", shortHash(hash), "mensagem", firstLine(str(c.get("comment"))), "autor", au.get("name"),
                    "email", au.get("email"), "data", au.get("date"), "link", commitLink(project, repo, hash)));
        }
        return page(items, skip, limit, items.size() >= limit);
    }

    private Object listarPullRequests(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        int limit = limit(a), skip = skip(a);
        String estado = has(a, "estado") ? str(a.get("estado")).toLowerCase(Locale.ROOT).trim() : "ativo";
        String status = switch (estado) {
            case "ativo", "active", "ativos" -> "active";
            case "concluido", "concluído", "completed", "concluidos" -> "completed";
            case "abandonado", "abandoned", "abandonados" -> "abandoned";
            case "todos", "all" -> "all";
            default -> throw new BusinessException("Estado inválido: use ativo, concluido, abandonado ou todos.");
        };
        String base = "/" + AzureDevOpsApi.seg(project) + "/_apis/git/"
                + (has(a, "repositorio") ? "repositories/" + AzureDevOpsApi.seg(str(a.get("repositorio")).trim()) + "/" : "") + "pullrequests";
        Map<String, Object> r = api.get(SC_CODE, base + "?searchCriteria.status=" + status + "&$top=" + limit + "&$skip=" + skip + "&" + API);
        String autor = has(a, "autor") ? str(a.get("autor")).toLowerCase(Locale.ROOT).trim() : null;
        List<Object> items = new ArrayList<>();
        int raw = 0;
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            raw++;
            Map<String, Object> pr = map(o);
            Map<String, Object> by = map(pr.get("createdBy"));
            if (autor != null && !(str(by.get("displayName")).toLowerCase(Locale.ROOT).contains(autor)
                    || str(by.get("uniqueName")).toLowerCase(Locale.ROOT).contains(autor))) continue;
            items.add(prRow(pr, project));
        }
        return page(items, skip, limit, raw >= limit);
    }

    private Map<String, Object> prRow(Map<String, Object> pr, String project) {
        Map<String, Object> repo = map(pr.get("repository"));
        String pj = str(map(repo.get("project")).get("name"));
        return row("id", pr.get("pullRequestId"), "titulo", pr.get("title"), "estado", pr.get("status"),
                "rascunho", pr.get("isDraft"), "autor", person(pr.get("createdBy")), "origem", branch(str(pr.get("sourceRefName"))),
                "destino", branch(str(pr.get("targetRefName"))), "repositorio", repo.get("name"), "criado_em", pr.get("creationDate"),
                "link", api.org() + "/" + AzureDevOpsApi.seg(pj.isEmpty() ? project : pj) + "/_git/" + AzureDevOpsApi.seg(str(repo.get("name")))
                        + "/pullrequest/" + pr.get("pullRequestId"));
    }

    private Object verPullRequest(Map<String, Object> a) throws IOException {
        long id = reqId(a, "id");
        Map<String, Object> pr = api.get(SC_CODE, "/_apis/git/pullrequests/" + id + "?" + API);
        Map<String, Object> repo = map(pr.get("repository"));
        String project = str(map(repo.get("project")).get("name"));
        Map<String, Object> out = prRow(pr, project);
        out.put("descricao", text(str(pr.get("description"))));
        out.put("status_do_merge", pr.get("mergeStatus"));
        List<Object> revisores = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(pr.get("reviewers"))) {
            Map<String, Object> rv = map(o);
            revisores.add(row("nome", rv.get("displayName"), "voto", vote(num(rv.get("vote"))), "obrigatorio", rv.get("isRequired")));
        }
        out.put("revisores", revisores);
        Map<String, Object> cm = api.get(SC_CODE, "/" + AzureDevOpsApi.seg(project) + "/_apis/git/repositories/" + AzureDevOpsApi.seg(str(repo.get("id")))
                + "/pullrequests/" + id + "/commits?" + API);
        List<Object> commits = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(cm.get("value"))) {
            Map<String, Object> c = map(o);
            String hash = str(c.get("commitId"));
            commits.add(row("hash", hash, "hash_curto", shortHash(hash), "mensagem", firstLine(str(c.get("comment"))),
                    "autor", map(c.get("author")).get("name"), "link", commitLink(project, str(repo.get("name")), hash)));
        }
        out.put("commits", commits);
        return out;
    }

    private static String vote(long v) {
        return v >= 10 ? "aprovou" : v >= 5 ? "aprovou com sugestões" : v == 0 ? "sem voto" : v <= -10 ? "rejeitou" : "aguardando o autor";
    }

    // ---------- Pipelines ----------

    private record Pipe(String project, long id, String name, String folder, String link) {}

    private Object listarPipelines(Map<String, Object> a) throws IOException {
        int limit = limit(a), skip = skip(a);
        List<Pipe> pipes = pipelines(projOpt(a));
        List<Object> all = new ArrayList<>();
        for (Pipe p : pipes) all.add(row("projeto", p.project(), "id", p.id(), "nome", p.name(), "pasta", p.folder(), "link", p.link()));
        return slice(all, skip, limit);
    }

    /** Pipelines de um projeto, ou de todos (ordenados por projeto e nome). */
    private List<Pipe> pipelines(String project) throws IOException {
        List<Pipe> out = new ArrayList<>();
        if (project != null) {
            out.addAll(pipelinesOf(project));
        } else {
            List<Callable<List<Pipe>>> jobs = new ArrayList<>();
            for (String p : projectNames()) jobs.add(() -> pipelinesOf(p));
            for (Object r : parallel(jobs)) {
                if (r instanceof List<?> l) for (Object p : l) out.add((Pipe) p);
                else if (r instanceof BusinessException e && e.status() == HttpStatus.UNAUTHORIZED) throw e;
            }
        }
        out.sort(Comparator.comparing((Pipe p) -> p.project().toLowerCase(Locale.ROOT)).thenComparing(p -> p.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    private List<Pipe> pipelinesOf(String project) throws IOException {
        Map<String, Object> r = api.get(SC_BUILD, "/" + AzureDevOpsApi.seg(project) + "/_apis/pipelines?$top=500&" + API);
        List<Pipe> out = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) {
            Map<String, Object> p = map(o);
            long id = num(p.get("id"));
            out.add(new Pipe(project, id, str(p.get("name")), str(p.get("folder")),
                    api.org() + "/" + AzureDevOpsApi.seg(project) + "/_build?definitionId=" + id));
        }
        return out;
    }

    private List<String> projectNames() throws IOException {
        List<String> names = testarConexao();
        if (names.size() > MAX_PROJECTS) names = names.subList(0, MAX_PROJECTS);
        return names;
    }

    private long resolvePipeline(String project, String ref) throws IOException {
        String t = ref.trim();
        if (t.matches("\\d{1,12}")) return Long.parseLong(t);
        List<Pipe> exact = new ArrayList<>(), part = new ArrayList<>();
        for (Pipe p : pipelinesOf(project)) {
            if (p.name().equalsIgnoreCase(t)) exact.add(p);
            else if (p.name().toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT))) part.add(p);
        }
        List<Pipe> c = exact.isEmpty() ? part : exact;
        if (c.isEmpty()) throw new BusinessException("Pipeline '" + t + "' não encontrado no projeto " + project + ".");
        if (c.size() > 1) throw new BusinessException("Mais de um pipeline combina com '" + t + "': "
                + String.join(", ", c.stream().limit(8).map(Pipe::name).toList()) + ". Informe o id ou o nome exato.");
        return c.get(0).id();
    }

    private String buildsPath(String project, Long pipeline, Map<String, Object> a, int top, String order, String status, String result) {
        StringBuilder q = new StringBuilder("/" + AzureDevOpsApi.seg(project) + "/_apis/build/builds?$top=" + top + "&queryOrder=" + order);
        if (pipeline != null) q.append("&definitions=").append(pipeline);
        if (has(a, "branch")) q.append("&branchName=").append(AzureDevOpsApi.q(fullBranch(str(a.get("branch")).trim())));
        if (status != null) q.append("&statusFilter=").append(status);
        if (result != null) q.append("&resultFilter=").append(result);
        return q + "&" + API;
    }

    private Object listarExecucoes(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        int limit = limit(a), skip = skip(a);
        Long pipe = has(a, "pipeline") ? resolvePipeline(project, str(a.get("pipeline"))) : null;
        String status = has(a, "status") ? switch (str(a.get("status")).toLowerCase(Locale.ROOT).trim()) {
            case "em_andamento", "inprogress", "em andamento" -> "inProgress";
            case "concluido", "concluído", "completed" -> "completed";
            case "cancelando", "cancelling" -> "cancelling";
            case "nao_iniciado", "notstarted", "não iniciado" -> "notStarted";
            case "todos", "all" -> "all";
            default -> throw new BusinessException("Status inválido: use em_andamento, concluido, cancelando, nao_iniciado ou todos.");
        } : null;
        String result = has(a, "resultado") ? resultFilter(str(a.get("resultado"))) : null;
        Map<String, Object> r = api.get(SC_BUILD, buildsPath(project, pipe, a, skip + limit, "queueTimeDescending", status, result));
        List<Object> all = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(r.get("value"))) all.add(buildRow(map(o), project));
        int raw = all.size();
        List<Object> items = new ArrayList<>(all.subList(Math.min(skip, raw), raw));
        return page(items, skip, limit, raw >= skip + limit);
    }

    private static String resultFilter(String v) {
        return switch (v.toLowerCase(Locale.ROOT).trim()) {
            case "sucesso", "succeeded" -> "succeeded";
            case "falha", "failed" -> "failed";
            case "parcial", "partiallysucceeded" -> "partiallySucceeded";
            case "cancelado", "canceled" -> "canceled";
            case "qualquer", "todos", "all", "" -> null;
            default -> throw new BusinessException("Resultado inválido: use sucesso, falha, parcial, cancelado ou qualquer.");
        };
    }

    private Map<String, Object> buildRow(Map<String, Object> b, String project) {
        Map<String, Object> repo = map(b.get("repository"));
        String pj = str(map(b.get("project")).get("name"));
        if (pj.isEmpty()) pj = project;
        String hash = str(b.get("sourceVersion"));
        long id = num(b.get("id"));
        String link = str(map(map(b.get("_links")).get("web")).get("href"));
        if (link.isEmpty()) link = api.org() + "/" + AzureDevOpsApi.seg(pj) + "/_build/results?buildId=" + id;
        Map<String, Object> row = row("projeto", pj, "pipeline", map(b.get("definition")).get("name"), "numero", b.get("buildNumber"), "id", id,
                "status", b.get("status"), "resultado", b.get("result"), "branch", branch(str(b.get("sourceBranch"))),
                "hash", hash, "hash_curto", shortHash(hash), "disparado_por", person(b.get("requestedFor")),
                "inicio", b.get("startTime"), "fim", b.get("finishTime"), "link", link);
        if ("TfsGit".equalsIgnoreCase(str(repo.get("type"))) && !hash.isEmpty()) {
            row.put("link_commit", commitLink(pj, str(repo.get("name")), hash));
        }
        return row;
    }

    private Object ultimoBuild(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        String result = has(a, "resultado") ? resultFilter(str(a.get("resultado"))) : "succeeded";
        String status = result == null ? null : "completed";
        if (has(a, "pipeline")) {
            long pipe = resolvePipeline(project, str(a.get("pipeline")));
            Map<String, Object> r = api.get(SC_BUILD, buildsPath(project, pipe, a, 1, "finishTimeDescending", status, result));
            List<?> v = AzureDevOpsApi.list(r.get("value"));
            if (v.isEmpty()) return row("encontrado", false, "mensagem", "Nenhum build"
                    + (result == null ? "" : " com resultado " + result) + " para esse pipeline" + (has(a, "branch") ? " nessa branch" : "") + ".");
            return buildRow(map(v.get(0)), project);
        }
        int limit = limit(a), skip = skip(a);
        List<Pipe> pipes = pipelines(project);
        List<Object> items = lastBuilds(pipes.subList(Math.min(skip, pipes.size()), Math.min(skip + limit, pipes.size())), a, status, result,
                "finishTimeDescending");
        return page(items, skip, limit, pipes.size() > skip + limit);
    }

    /** Último build de cada pipeline, em paralelo (até CONCURRENCY chamadas ao mesmo tempo). */
    private List<Object> lastBuilds(List<Pipe> pipes, Map<String, Object> a, String status, String result, String order) {
        List<Callable<Object>> jobs = new ArrayList<>();
        for (Pipe p : pipes) {
            jobs.add(() -> {
                Map<String, Object> r = api.get(SC_BUILD, buildsPath(p.project(), p.id(), a, 1, order, status, result));
                List<?> v = AzureDevOpsApi.list(r.get("value"));
                Map<String, Object> row = v.isEmpty()
                        ? row("projeto", p.project(), "pipeline", p.name(), "id_pipeline", p.id(), "resultado", "sem builds", "link", p.link())
                        : buildRow(map(v.get(0)), p.project());
                if (v.isEmpty()) return row;
                row.put("projeto", p.project());
                row.put("pipeline", p.name());
                return row;
            });
        }
        List<Object> out = new ArrayList<>();
        List<Object> results = parallel(jobs);
        for (int k = 0; k < results.size(); k++) {
            Object r = results.get(k);
            if (r instanceof Exception e) {
                Pipe p = pipes.get(k);
                if (e instanceof BusinessException be && be.status() == HttpStatus.UNAUTHORIZED) throw be;
                out.add(row("projeto", p.project(), "pipeline", p.name(), "resultado", "erro: " + ToolPolicy.summarize(api.scrub(e.getMessage()), 200), "link", p.link()));
            } else out.add(r);
        }
        return out;
    }

    private Object resumoUltimosBuilds(Map<String, Object> a) throws IOException {
        int limit = limit(a), skip = skip(a);
        boolean ok = Boolean.TRUE.equals(a.get("somente_sucesso")) || "true".equalsIgnoreCase(str(a.get("somente_sucesso")));
        String project = has(a, "projeto") && !isAll(str(a.get("projeto"))) ? str(a.get("projeto")).trim() : null;
        List<Pipe> pipes = pipelines(project);
        List<Pipe> part = pipes.subList(Math.min(skip, pipes.size()), Math.min(skip + limit, pipes.size()));
        List<Object> rows = lastBuilds(part, Map.of(), ok ? "completed" : null, ok ? "succeeded" : null,
                ok ? "finishTimeDescending" : "queueTimeDescending");
        StringBuilder sb = new StringBuilder("| Projeto | Pipeline | Branch | Hash curto | Hash completo | Resultado | Data | Link |\n|---|---|---|---|---|---|---|---|\n");
        for (Object o : rows) {
            Map<String, Object> r = map(o);
            String res = !str(r.get("resultado")).isEmpty() ? str(r.get("resultado")) : str(r.get("status"));
            String date = !str(r.get("fim")).isEmpty() ? str(r.get("fim")) : str(r.get("inicio"));
            sb.append("| ").append(cell(r.get("projeto"))).append(" | ").append(cell(r.get("pipeline"))).append(" | ").append(cell(r.get("branch")))
                    .append(" | ").append(cell(r.get("hash_curto"))).append(" | ").append(cell(r.get("hash"))).append(" | ").append(cell(res))
                    .append(" | ").append(cell(date)).append(" | ").append(cell(r.get("link"))).append(" |\n");
        }
        int restante = pipes.size() - skip - rows.size();
        sb.append("\nPipelines: ").append(pipes.size()).append(" no total; mostrando ").append(rows.size()).append(" a partir de ").append(skip).append('.');
        if (restante > 0) sb.append(" Para carregar mais use pular=").append(skip + rows.size()).append('.');
        return sb.toString();
    }

    private Object verBuild(Map<String, Object> a) throws IOException {
        String project = projReq(a);
        long id = reqId(a, "id");
        String base = "/" + AzureDevOpsApi.seg(project) + "/_apis/build/builds/" + id;
        Map<String, Object> out = buildRow(api.get(SC_BUILD, base + "?" + API), project);
        List<Object> falhas = new ArrayList<>();
        try {
            for (Object o : AzureDevOpsApi.list(api.get(SC_BUILD, base + "/timeline?" + API).get("records"))) {
                Map<String, Object> rec = map(o);
                String res = str(rec.get("result"));
                if (!res.equals("failed") && !res.equals("canceled") && !res.equals("abandoned")) continue;
                List<String> msgs = new ArrayList<>();
                for (Object i : AzureDevOpsApi.list(rec.get("issues"))) {
                    if ("error".equalsIgnoreCase(str(map(i).get("type"))) && msgs.size() < 3) msgs.add(ToolPolicy.summarize(str(map(i).get("message")), 300));
                }
                falhas.add(row("nome", rec.get("name"), "tipo", rec.get("type"), "resultado", res, "erros", msgs));
                if (falhas.size() >= 30) break;
            }
        } catch (BusinessException e) {
            if (e.status() != HttpStatus.NOT_FOUND) throw e;
        }
        out.put("etapas_com_falha", falhas);
        List<Object> arts = new ArrayList<>();
        for (Object o : AzureDevOpsApi.list(api.get(SC_BUILD, base + "/artifacts?" + API).get("value"))) arts.add(map(o).get("name"));
        out.put("artefatos", arts);
        return out;
    }

    // ---------- paralelismo ----------

    /** Roda as tarefas com no máximo CONCURRENCY ao mesmo tempo; cada posição vem com o valor ou com a exceção. */
    static <T> List<Object> parallel(List<Callable<T>> jobs) {
        if (jobs.isEmpty()) return List.of();
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(CONCURRENCY, jobs.size()));
        try {
            List<Future<T>> fs = new ArrayList<>();
            for (Callable<T> j : jobs) fs.add(ex.submit(j));
            List<Object> out = new ArrayList<>();
            for (Future<T> f : fs) {
                try {
                    out.add(f.get());
                } catch (java.util.concurrent.ExecutionException e) {
                    out.add(e.getCause() instanceof Exception c ? c : e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    out.add(new IOException("Chamada interrompida."));
                    break;
                }
            }
            return out;
        } finally {
            ex.shutdownNow();
        }
    }

    // ---------- utilidades ----------

    private static boolean isAll(String s) {
        String t = s.trim().toLowerCase(Locale.ROOT);
        return t.equals("todos") || t.equals("*") || t.equals("all");
    }

    private String projOpt(Map<String, Object> a) {
        if (has(a, "projeto")) return isAll(str(a.get("projeto"))) ? null : str(a.get("projeto")).trim();
        return defaultProject;
    }

    private String projReq(Map<String, Object> a) {
        String p = projOpt(a);
        if (p == null) throw new BusinessException("Informe o projeto (não há projeto padrão na conexão).");
        return p;
    }

    private static boolean has(Map<String, Object> a, String k) {
        return a.get(k) != null && !String.valueOf(a.get(k)).isBlank();
    }

    private static String req(Map<String, Object> a, String k) {
        if (!has(a, k)) throw new BusinessException("Informe '" + k + "'.");
        return str(a.get(k)).trim();
    }

    private static long reqId(Map<String, Object> a, String k) {
        Object v = a.get(k);
        try {
            long n = v instanceof Number x ? x.longValue() : Long.parseLong(String.valueOf(v).trim().replaceFirst("^#", ""));
            if (n <= 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new BusinessException("'" + k + "' deve ser um número.");
        }
    }

    private static int limit(Map<String, Object> a) {
        return intArg(a.get("limite"), DEFAULT_LIMIT, 1, MAX_LIMIT);
    }

    private static int skip(Map<String, Object> a) {
        return intArg(a.get("pular"), 0, 0, MAX_SKIP);
    }

    private static int intArg(Object v, int def, int min, int max) {
        if (v == null || String.valueOf(v).isBlank()) return def;
        try {
            long n = v instanceof Number x ? x.longValue() : Long.parseLong(String.valueOf(v).trim());
            return (int) Math.max(min, Math.min(max, n));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static Object priority(Object v) {
        long n = reqId(Map.of("prioridade", v), "prioridade");
        if (n > 4) throw new BusinessException("Prioridade deve ir de 1 a 4.");
        return n;
    }

    private static Map<String, Object> op(String field, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", "add");
        m.put("path", "/fields/" + field);
        m.put("value", value);
        return m;
    }

    /** Literal WIQL entre aspas simples (aspas dentro do valor dobram). */
    static String lit(String v) {
        return "'" + v.replace("'", "''") + "'";
    }

    /** Texto do usuário vira HTML seguro para os campos do Azure DevOps. */
    static String html(String t) {
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r\n", "\n").replace("\n", "<br>");
    }

    /** HTML do Azure DevOps vira texto simples. */
    static String text(String h) {
        return h.replaceAll("(?i)<br\\s*/?>|</p>|</div>|</li>", "\n").replaceAll("<[^>]*>", "")
                .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
                .replaceAll("\n{3,}", "\n\n").trim();
    }

    private static String cell(Object o) {
        return str(o).replace("|", "/").replace("\n", " ");
    }

    private static String branch(String ref) {
        return ref.startsWith("refs/heads/") ? ref.substring(11) : ref;
    }

    private static String fullBranch(String b) {
        return b.startsWith("refs/") ? b : "refs/heads/" + b;
    }

    private static String shortHash(Object h) {
        String s = str(h);
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    private static String firstLine(String s) {
        int n = s.indexOf('\n');
        return ToolPolicy.summarize(n < 0 ? s : s.substring(0, n), 300);
    }

    private String commitLink(String project, String repo, String hash) {
        return api.org() + "/" + AzureDevOpsApi.seg(project) + "/_git/" + AzureDevOpsApi.seg(repo) + "/commit/" + hash;
    }

    private static Object person(Object o) {
        if (o instanceof Map<?, ?> m) {
            Object n = m.get("displayName");
            Object u = m.get("uniqueName");
            return n == null ? u : u == null ? n : n + " <" + u + ">";
        }
        return o;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }

    /** Linha de resultado a partir de pares chave/valor; valores nulos ficam de fora. */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) if (kv[k + 1] != null) m.put((String) kv[k], kv[k + 1]);
        return m;
    }

    private static Object slice(List<Object> all, int skip, int limit) {
        int from = Math.min(skip, all.size());
        List<Object> items = new ArrayList<>(all.subList(from, Math.min(from + limit, all.size())));
        return page(items, skip, limit, all.size() > from + limit);
    }

    /** @param mais true se pode haver mais resultados depois destes (o modelo repete a chamada com 'pular') */
    private static Object page(List<Object> items, int skip, int limit, boolean mais) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total_nesta_pagina", items.size());
        m.put("itens", items);
        if (mais) {
            m.put("tem_mais", true);
            m.put("proximo_pular", skip + items.size());
        }
        return m;
    }
}
