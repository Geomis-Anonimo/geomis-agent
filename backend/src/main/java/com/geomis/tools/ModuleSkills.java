package com.geomis.tools;

import com.geomis.docs.DocService;
import com.geomis.lembretes.Aviso;
import com.geomis.lembretes.Lembrete;
import com.geomis.lembretes.LembreteService;
import com.geomis.lembretes.Recorrencia;
import com.geomis.sites.Site;
import com.geomis.sites.SiteFile;
import com.geomis.sites.SiteService;
import com.geomis.sites.SiteTexto;
import com.geomis.segredos.CofreDeSegredos;
import com.geomis.tarefas.Tarefa;
import com.geomis.tarefas.TarefaService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Skills dos módulos Lembretes, Tarefas, Documentos e Sites.
 * Apagar qualquer coisa nasce como "Perguntar antes". Mudar o acesso de um site NÃO é skill:
 * só o dono, pelo painel, decide quem vê um site.
 */
@Configuration
public class ModuleSkills {
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    // ---------- helpers ----------

    static Map<String, Object> obj(Map<String, Object> props, String... required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "object");
        m.put("properties", props);
        if (required.length > 0) m.put("required", List.of(required));
        m.put("additionalProperties", false);
        return m;
    }

    static Map<String, Object> str(String desc, int max) {
        return Map.of("type", "string", "description", desc, "maxLength", max);
    }

    static Map<String, Object> integer(String desc) {
        return Map.of("type", "integer", "description", desc, "minimum", 0);
    }

    static Map<String, Object> props(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    static String s(Map<String, Object> a, String k) {
        return a.get(k) instanceof String v ? v : null;
    }

    static Long l(Map<String, Object> a, String k) {
        return a.get(k) instanceof Number n ? n.longValue() : null;
    }

    static Integer i(Map<String, Object> a, String k) {
        return a.get(k) instanceof Number n ? n.intValue() : null;
    }

    @SuppressWarnings("unchecked")
    static List<String> strList(Map<String, Object> a, String k) {
        List<String> out = new ArrayList<>();
        if (a.get(k) instanceof List<?> l) for (Object o : l) if (o instanceof String v) out.add(v);
        return out;
    }

    static InternalSkill skill(String name, String desc, Map<String, Object> schema, String perm, boolean destructive,
                               java.util.function.BiFunction<Map<String, Object>, InternalSkill.Context, String> run) {
        return new InternalSkill() {
            public String name() { return name; }
            public String description() { return desc; }
            public Map<String, Object> inputSchema() { return schema; }
            public String defaultPermission() { return perm; }
            public boolean destructive() { return destructive; }
            public String run(Map<String, Object> args, Context ctx) { return run.apply(args, ctx); }
        };
    }

    // ---------- lembretes ----------

    static final Map<String, Object> RECORRENCIA = obj(props(
            "tipo", Map.of("type", "string", "enum", List.of("UNICA", "DIARIA", "SEMANAL", "MENSAL")),
            "dataHora", str("UNICA: data e hora local de São Paulo, ex. 2026-12-18T15:00:00", 30),
            "hora", str("DIARIA/SEMANAL/MENSAL: HH:mm", 8),
            "diaSemana", Map.of("type", "string", "enum", List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")),
            "diaMes", Map.of("type", "integer", "minimum", 1, "maximum", 31)), "tipo");

    static final Map<String, Object> LEMBRETE_PROPS = props(
            "titulo", str("Título curto", 200),
            "mensagem", str("Texto do aviso em linguagem natural: assunto, pendências, quem participa", 4000),
            "descricao", str("Descrição opcional", 4000),
            "recorrencia", RECORRENCIA,
            "antecedenciaMin", Map.of("type", "integer", "minimum", 0, "maximum", 10080, "description", "Minutos antes (padrão 5)"),
            "contextoMd", str("Caminho .md dos Documentos ligado ao assunto", 500),
            "participantes", Map.of("type", "array", "maxItems", 30, "items", obj(props(
                    "nome", str("Nome", 80), "detalhe", str("Ex.: empresa, cargo", 120)), "nome")));

    @SuppressWarnings("unchecked")
    static LembreteService.Input lembreteInput(Map<String, Object> a) {
        Map<String, Object> r = a.get("recorrencia") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        Recorrencia rec;
        try {
            rec = new Recorrencia(s(r, "tipo"),
                    s(r, "dataHora") == null ? null : LocalDateTime.parse(s(r, "dataHora")),
                    s(r, "hora") == null ? null : LocalTime.parse(s(r, "hora")),
                    s(r, "diaSemana") == null ? null : DayOfWeek.valueOf(s(r, "diaSemana")), i(r, "diaMes"));
        } catch (DateTimeException | IllegalArgumentException e) {
            throw new com.geomis.common.BusinessException("Recorrência com data, hora ou dia inválido.");
        }
        List<Aviso.Participante> ps = new ArrayList<>();
        if (a.get("participantes") instanceof List<?> l) {
            for (Object o : l) if (o instanceof Map<?, ?> p && p.get("nome") instanceof String n) {
                ps.add(new Aviso.Participante(n, p.get("detalhe") instanceof String d ? d : null));
            }
        }
        return new LembreteService.Input(s(a, "titulo"), s(a, "descricao"), s(a, "mensagem"), rec, i(a, "antecedenciaMin"),
                s(a, "contextoMd"), ps);
    }

    static String lembreteLinha(Lembrete l) {
        return "#" + l.getId() + " " + l.getTitulo() + " | " + l.recorrencia().descrever()
                + (l.getProximaOcorrencia() == null ? "" : " | próximo: "
                   + l.getProximaOcorrencia().atZoneSameInstant(Recorrencia.FUSO).format(DT))
                + (l.isAtivo() ? "" : " | inativo")
                + (l.getContextoMd() == null ? "" : " | " + l.getContextoMd());
    }

    @Bean
    InternalSkill listarLembretesSkill(LembreteService svc) {
        return skill("listar_lembretes", "Lista os lembretes (ativos por padrão) com a próxima ocorrência.",
                obj(props("incluir_inativos", Map.of("type", "boolean"))), ToolPolicy.ALLOW, false, (a, c) -> {
                    List<Lembrete> list = svc.listar(Boolean.TRUE.equals(a.get("incluir_inativos")) ? null : Boolean.TRUE);
                    if (list.isEmpty()) return "Nenhum lembrete.";
                    StringBuilder sb = new StringBuilder();
                    for (Lembrete l : list) sb.append(lembreteLinha(l)).append('\n');
                    return sb.toString().trim();
                });
    }

    @Bean
    InternalSkill listarCanaisNotificacoesSkill(com.geomis.notify.NotificationService notify,
                                                com.geomis.settings.SettingsService settings) {
        return skill("listar_canais_notificacoes", "Mostra por quais canais (Discord, WhatsApp, Push) cada tipo de aviso "
                        + "(lembretes, alertas, aprovações, evoluções de código) sai hoje, conforme a tela Notificações, e se o canal está configurado. "
                        + "Use antes de criar lembretes. Não mostra URLs nem segredos.",
                obj(props()), ToolPolicy.ALLOW, false, (a, c) -> {
                    Map<String, Boolean> pronto = new LinkedHashMap<>();
                    pronto.put("DISCORD", notify.discordHint().isPresent());
                    pronto.put("WHATSAPP", settings.agentGroupJid().isPresent());
                    pronto.put("PUSH", !notify.devices().isEmpty());
                    Map<String, String> nomeEvento = Map.of("LEMBRETE", "Lembretes", "ALERTA", "Alertas de monitoramento",
                            "APROVACAO", "Aprovações", "EVOLUCAO", "Evoluções de código");
                    StringBuilder sb = new StringBuilder("Canais configurados: ");
                    pronto.forEach((k, v) -> sb.append(k).append(v ? " (sim) " : " (não configurado) "));
                    sb.append('\n');
                    for (com.geomis.notify.NotificationService.Event e : com.geomis.notify.NotificationService.Event.values()) {
                        List<String> on = new ArrayList<>();
                        for (var r : notify.rules()) {
                            if (r.getEvent().equals(e.name()) && r.isEnabled()) {
                                on.add(r.getChannel() + (pronto.get(r.getChannel()) ? "" : " (sem configuração, não envia)"));
                            }
                        }
                        sb.append(nomeEvento.get(e.name())).append(": ").append(on.isEmpty() ? "nenhum canal" : String.join(", ", on)).append('\n');
                    }
                    sb.append("Obs.: hoje o canal vale para todos os lembretes; escolher canal por lembrete ainda não existe.");
                    return sb.toString();
                });
    }

    @Bean
    InternalSkill criarLembreteSkill(LembreteService svc) {
        return skill("criar_lembrete", "Cria um lembrete. Escreva a mensagem em linguagem natural com o contexto do assunto. "
                        + "Horários são de São Paulo. O aviso sai pelos canais escolhidos em Notificações.",
                obj(LEMBRETE_PROPS, "titulo", "recorrencia"), ToolPolicy.ALLOW, false,
                (a, c) -> "Criado: " + lembreteLinha(svc.criar(lembreteInput(a))));
    }

    @Bean
    InternalSkill atualizarLembreteSkill(LembreteService svc) {
        Map<String, Object> p = new LinkedHashMap<>(LEMBRETE_PROPS);
        p.put("id", integer("Número do lembrete"));
        return skill("atualizar_lembrete", "Substitui um lembrete inteiro (mantém o número). Envie todos os campos.",
                obj(p, "id", "titulo", "recorrencia"), ToolPolicy.ALLOW, false,
                (a, c) -> "Atualizado: " + lembreteLinha(svc.atualizar(l(a, "id"), lembreteInput(a))));
    }

    @Bean
    InternalSkill removerLembreteSkill(LembreteService svc) {
        return skill("remover_lembrete", "Apaga um lembrete.", obj(props("id", integer("Número do lembrete")), "id"),
                ToolPolicy.ASK, true, (a, c) -> {
                    Lembrete l = svc.get(l(a, "id"));
                    svc.remover(l.getId());
                    return "Lembrete #" + l.getId() + " (" + l.getTitulo() + ") apagado.";
                });
    }

    // ---------- tarefas ----------

    static String tarefaLinha(Tarefa t) {
        return "#" + t.getId() + " [" + t.getStatus() + "/" + t.getPrioridade() + "] " + t.getTitulo()
                + (t.getTags().isEmpty() ? "" : " #" + String.join(" #", t.getTags()))
                + (t.getMotivoBloqueio() == null ? "" : " | bloqueio: " + t.getMotivoBloqueio());
    }

    @Bean
    InternalSkill listarSquadsProjetosSkill(TarefaService svc, com.geomis.tarefas.EmpresaRepository empresas) {
        return skill("listar_squads_projetos", "Lista empresas, times (squads) e projetos do board (ids, slugs e pasta de Documentos) para criar ou filtrar tarefas.",
                InternalSkill.noArgs(), ToolPolicy.ALLOW, false, (a, c) -> {
                    StringBuilder sb = new StringBuilder();
                    Map<Long, String> nomes = new java.util.HashMap<>();
                    empresas.findAll().forEach(e -> nomes.put(e.getId(), e.getNome()));
                    for (var sq : svc.listarSquads(false)) {
                        sb.append("Squad #").append(sq.getId()).append(' ').append(sq.getSlug()).append(" (").append(sq.getNome()).append(")")
                                .append(sq.getEmpresaId() == null ? " · sem empresa" : " · empresa: " + nomes.get(sq.getEmpresaId()))
                                .append(sq.getPasta() == null ? "" : " · pasta: " + sq.getPasta()).append("\n");
                        for (var p : svc.listarProjetos(sq.getId(), false)) {
                            sb.append("  Projeto #").append(p.getId()).append(' ').append(p.getSlug()).append(" (").append(p.getNome()).append(")")
                                    .append(p.getContextoMd() == null ? "" : " · documento: " + p.getContextoMd()).append("\n");
                        }
                    }
                    return sb.length() == 0 ? "Nenhum squad cadastrado." : sb.toString().trim();
                });
    }

    @Bean
    InternalSkill criarSquadSkill(TarefaService svc) {
        return skill("criar_squad", "Cria um squad no board (sem squad não dá para criar tarefa). Slug: minúsculas, números, - ou _.",
                obj(props("slug", str("Ex.: guardian", 60), "nome", str("Nome de exibição", 120)), "slug", "nome"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    var sq = svc.salvarSquad(null, new TarefaService.SquadInput(s(a, "slug"), s(a, "nome"), null, false));
                    return "Squad criado: #" + sq.getId() + " " + sq.getSlug() + " (" + sq.getNome() + ")";
                });
    }

    @Bean
    InternalSkill criarProjetoSkill(TarefaService svc) {
        return skill("criar_projeto", "Cria um projeto dentro de um squad. documento = caminho .md dos Documentos que dá o contexto do projeto.",
                obj(props("squadId", integer("Squad"), "slug", str("Ex.: guardian_whatsapp", 60), "nome", str("Nome", 120),
                        "descricao", str("Descrição", 4000), "documento", str("Caminho .md (opcional)", 500)), "squadId", "slug", "nome"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    var p = svc.salvarProjeto(null, new TarefaService.ProjetoInput(l(a, "squadId"), s(a, "slug"), s(a, "nome"),
                            s(a, "descricao"), s(a, "documento"), false));
                    return "Projeto criado: #" + p.getId() + " " + p.getSlug() + " (" + p.getNome() + ")";
                });
    }

    @Bean
    InternalSkill listarTarefasSkill(TarefaService svc) {
        return skill("listar_tarefas", "Lista tarefas do board com filtros opcionais.",
                obj(props("squadId", integer("Squad"), "projetoId", integer("Projeto (0 = sem projeto)"),
                        "status", Map.of("type", "array", "items", Map.of("type", "string", "enum", List.of("A_FAZER", "FAZENDO", "BLOQUEADO", "FEITO"))),
                        "busca", str("Texto (sem acento)", 100), "tag", str("Tag", 30))),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    List<Tarefa> list = svc.listarTarefas(new TarefaService.Filtro(l(a, "squadId"), l(a, "projetoId"),
                            strList(a, "status"), null, s(a, "tag"), s(a, "busca"), null));
                    if (list.isEmpty()) return "Nenhuma tarefa.";
                    StringBuilder sb = new StringBuilder();
                    list.stream().limit(100).forEach(t -> sb.append(tarefaLinha(t)).append('\n'));
                    return sb.toString().trim();
                });
    }

    @Bean
    InternalSkill criarTarefaSkill(TarefaService svc) {
        return skill("criar_tarefa", "Cria uma tarefa no fim da coluna. BLOQUEADO exige motivoBloqueio. "
                        + "Tarefa feita a partir de um documento: link = caminho .md do documento.",
                obj(props("squadId", integer("Squad"), "projetoId", integer("Projeto (opcional)"), "titulo", str("Título", 200),
                        "descricao", str("Descrição", 8000),
                        "status", Map.of("type", "string", "enum", List.of("A_FAZER", "FAZENDO", "BLOQUEADO", "FEITO")),
                        "prioridade", Map.of("type", "string", "enum", List.of("BAIXA", "MEDIA", "ALTA", "URGENTE")),
                        "tags", Map.of("type", "array", "items", str("tag", 30), "maxItems", 15),
                        "link", str("URL ou caminho .md", 500), "motivoBloqueio", str("Motivo", 500)), "squadId", "titulo"),
                ToolPolicy.ALLOW, false, (a, c) -> "Criada: " + tarefaLinha(svc.criar(new TarefaService.TarefaInput(
                        l(a, "squadId"), l(a, "projetoId"), s(a, "titulo"), s(a, "descricao"), s(a, "status"),
                        s(a, "prioridade"), strList(a, "tags"), s(a, "link"), s(a, "motivoBloqueio")))));
    }

    @Bean
    InternalSkill moverTarefaSkill(TarefaService svc) {
        return skill("mover_tarefa", "Move a tarefa de coluna (A_FAZER, FAZENDO, BLOQUEADO com motivo, FEITO).",
                obj(props("id", integer("Tarefa"),
                        "status", Map.of("type", "string", "enum", List.of("A_FAZER", "FAZENDO", "BLOQUEADO", "FEITO")),
                        "motivoBloqueio", str("Obrigatório para BLOQUEADO", 500)), "id", "status"),
                ToolPolicy.ALLOW, false,
                (a, c) -> "Movida: " + tarefaLinha(svc.mover(l(a, "id"), s(a, "status"), null, s(a, "motivoBloqueio"))));
    }

    @Bean
    InternalSkill removerTarefaSkill(TarefaService svc) {
        return skill("remover_tarefa", "Apaga uma tarefa.", obj(props("id", integer("Tarefa")), "id"), ToolPolicy.ASK, true,
                (a, c) -> {
                    Tarefa t = svc.get(l(a, "id"));
                    svc.remover(t.getId());
                    return "Tarefa #" + t.getId() + " apagada.";
                });
    }

    // ---------- documentos ----------

    @Bean
    InternalSkill listarDocsSkill(DocService svc) {
        return skill("listar_docs", "Lista os caminhos dos Documentos (opcionalmente só de uma pasta).",
                obj(props("pasta", str("Prefixo de pasta, ex. guardian/projects", 500))), ToolPolicy.ALLOW, false, (a, c) -> {
                    String pasta = s(a, "pasta");
                    StringBuilder sb = new StringBuilder();
                    int n = 0;
                    for (var e : svc.tree()) {
                        if (pasta != null && !pasta.isBlank() && !e.path().startsWith(pasta.replaceAll("/+$", "") + "/")) continue;
                        if (n++ >= 400) { sb.append("… (lista cortada; filtre por pasta)"); break; }
                        sb.append(e.folder() ? "📁 " : "   ").append(e.path()).append('\n');
                    }
                    return sb.length() == 0 ? "Nenhum documento." : sb.toString().trim();
                });
    }

    @Bean
    InternalSkill lerAnexoSkill(com.geomis.agent.AttachmentService svc) {
        return skill("ler_anexo", "Lê o texto de um arquivo anexado no chat (marca \"📎 … anexo <id>\"), em partes de 18.000 caracteres. "
                        + "Use para anexos grandes (a mensagem diz onde continuar) ou de mensagens anteriores. Anexos somem após 30 dias.",
                obj(props("id", str("Id do anexo (uuid)", 36), "inicio", integer("Caractere inicial (padrão 0)")), "id"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    java.util.UUID id;
                    try {
                        id = java.util.UUID.fromString(s(a, "id"));
                    } catch (IllegalArgumentException e) {
                        return "Id de anexo inválido.";
                    }
                    Long inicio = l(a, "inicio");
                    return svc.pagina(id, inicio == null ? 0 : (int) Math.min(inicio, Integer.MAX_VALUE));
                });
    }

    @Bean
    InternalSkill lerDocSkill(DocService svc) {
        return skill("ler_doc", "Lê um documento pelo caminho.", obj(props("caminho", str("Caminho do arquivo", 500)), "caminho"),
                ToolPolicy.ALLOW, false, (a, c) -> svc.read(s(a, "caminho")).getContent());
    }

    @Bean
    InternalSkill buscarDocsSkill(DocService svc) {
        return skill("buscar_docs", "Busca texto no nome e no conteúdo dos Documentos.",
                obj(props("texto", str("O que procurar (mín. 2 caracteres)", 100)), "texto"), ToolPolicy.ALLOW, false, (a, c) -> {
                    var hits = svc.search(s(a, "texto"), 20);
                    if (hits.isEmpty()) return "Nada encontrado.";
                    StringBuilder sb = new StringBuilder();
                    for (var h : hits) sb.append(h.path()).append(": ").append(h.snippet()).append('\n');
                    return sb.toString().trim();
                });
    }

    @Bean
    InternalSkill salvarDocSkill(DocService svc) {
        return skill("salvar_doc", "Cria ou substitui um documento de texto (ex.: ata, daily, README). Substituir apaga o conteúdo anterior. "
                        + "Caminho novo segue o padrão Empresa/<time>/dailies/AAAA-MM-DD-daily.md ou "
                        + "Empresa/<time>/projects/<projeto>/(README.md | reunioes/AAAA-MM-DD-<assunto>.md); fora dele, a ferramenta "
                        + "avisa e não salva: corrija o caminho, ou repita com fora_do_padrao=true se o dono pediu esse caminho. "
                        + "A área Sistema/Módulos (documentação do agente) só aceita README.md (índice ou Sistema/Módulos/projects/<modulo>/README.md); "
                        + "a versão anterior fica guardada.",
                obj(props("caminho", str("Caminho, ex. GAC/guardian/dailies/2026-12-11-daily.md", 500), "conteudo", str("Conteúdo completo", 1_000_000),
                        "fora_do_padrao", Map.of("type", "boolean", "description", "Só se o dono pediu um caminho fora do padrão")),
                        "caminho", "conteudo"), ToolPolicy.ALLOW, false, (a, c) -> {
                    List<String> avisos = svc.avisos(s(a, "caminho"), false);
                    if (!avisos.isEmpty() && !Boolean.TRUE.equals(a.get("fora_do_padrao"))) {
                        return "Não salvei: caminho fora do padrão de pastas (README.md da raiz de Documentos).\n- "
                                + String.join("\n- ", avisos)
                                + "\nCorrija o caminho, ou repita com fora_do_padrao=true se o dono pediu exatamente esse caminho.";
                    }
                    var n = svc.writeAgente(s(a, "caminho"), s(a, "conteudo"));
                    return "Salvo: " + n.getPath() + " (" + n.getSizeBytes() + " bytes)";
                });
    }

    @Bean
    InternalSkill versoesDocSkill(DocService svc) {
        return skill("versoes_doc", "Lista as versões anteriores de um README da área Sistema/Módulos (documentação do agente), da mais nova para a mais antiga.",
                obj(props("caminho", str("Caminho do README", 500)), "caminho"), ToolPolicy.ALLOW, false, (a, c) -> {
                    var lista = svc.versoes(s(a, "caminho"));
                    if (lista.isEmpty()) return "Sem versões anteriores.";
                    StringBuilder sb = new StringBuilder();
                    for (var v : lista) sb.append("versão ").append(v.id()).append(" | ").append(v.criadaEm()).append(" | ").append(v.bytes()).append(" bytes\n");
                    return sb.toString().trim();
                });
    }

    @Bean
    InternalSkill restaurarDocSkill(DocService svc) {
        return skill("restaurar_doc", "Restaura uma versão anterior de um README da área Sistema/Módulos (use versoes_doc para ver os ids). "
                        + "Só a pedido do dono; o conteúdo atual vira mais uma versão.",
                obj(props("caminho", str("Caminho do README", 500), "versao", integer("Id da versão")), "caminho", "versao"),
                ToolPolicy.ASK, false, (a, c) -> {
                    var n = svc.restaurar(s(a, "caminho"), l(a, "versao"));
                    return "Restaurado: " + n.getPath() + " (" + n.getSizeBytes() + " bytes)";
                });
    }

    @Bean
    InternalSkill apagarDocSkill(DocService svc) {
        return skill("apagar_doc", "Apaga um documento ou uma pasta inteira.", obj(props("caminho", str("Caminho", 500)), "caminho"),
                ToolPolicy.ASK, true, (a, c) -> "Apagados: " + svc.delete(s(a, "caminho")) + " itens.");
    }

    @Bean
    InternalSkill moverDocSkill(DocService svc) {
        return skill("mover_doc", "Renomeia ou move um documento ou uma pasta inteira. Os times, projetos, tarefas (link) e lembretes "
                        + "ligados a ela acompanham o caminho novo (nada é recriado). Use isto em vez de salvar_doc + apagar_doc.",
                obj(props("de", str("Caminho atual", 500), "para", str("Caminho novo", 500)), "de", "para"),
                ToolPolicy.ASK, false, (a, c) -> {
                    svc.move(s(a, "de"), s(a, "para"));
                    return "Movido: " + s(a, "de") + " → " + s(a, "para");
                });
    }

    // ---------- sites ----------

    @Bean
    InternalSkill listarSitesSkill(SiteService svc) {
        return skill("listar_sites", "Lista os sites (subdomínio, título e acesso).", InternalSkill.noArgs(), ToolPolicy.ALLOW, false, (a, c) -> {
            List<Site> list = svc.list();
            if (list.isEmpty()) return "Nenhum site.";
            StringBuilder sb = new StringBuilder();
            for (Site s : list) sb.append(s.getSlug()).append(" | ").append(s.getTitulo()).append(" | acesso: ").append(s.getAcesso()).append('\n');
            return sb.toString().trim();
        });
    }

    @Bean
    InternalSkill criarSiteSkill(SiteService svc) {
        return skill("criar_site", "Cria um site estático no subdomínio <nome>. Nasce com acesso 'login' (só o dono vê); "
                        + "o dono muda o acesso no painel. Depois grave os arquivos com salvar_arquivo_site.",
                obj(props("nome", str("Subdomínio: minúsculas, números e hífen", 40), "titulo", str("Título", 120)), "nome"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    Site s = svc.create(s(a, "nome"), s(a, "titulo"));
                    return "Site criado: " + s.getSlug() + " (acesso: login). Já tem um index.html inicial.";
                });
    }

    @Bean
    InternalSkill listarArquivosSiteSkill(SiteService svc) {
        return skill("listar_arquivos_site", "Lista os arquivos de um site.", obj(props("nome", str("Site", 40)), "nome"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    StringBuilder sb = new StringBuilder();
                    for (SiteFile f : svc.files(s(a, "nome"))) sb.append(f.getPath()).append(" (").append(f.getContent().length()).append(" caracteres)\n");
                    return sb.length() == 0 ? "Site sem arquivos." : sb.toString().trim();
                });
    }

    @Bean
    InternalSkill lerArquivoSiteSkill(SiteService svc, CofreDeSegredos cofre) {
        return skill("ler_arquivo_site", "Lê um arquivo de um site, em partes de até 18.000 caracteres. Se vier cortado, a resposta diz "
                        + "o tamanho total e o inicio para continuar.",
                obj(props("nome", str("Site", 40), "caminho", str("Ex.: index.html", 200),
                        "inicio", integer("Caractere inicial (padrão 0)"),
                        "tamanho", integer("Quantos caracteres (padrão e máximo 18000)")), "nome", "caminho"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    SiteFile f = svc.readFile(s(a, "nome"), s(a, "caminho"));
                    // os segredos são ocultados no arquivo inteiro, antes do corte: um segredo partido não seria reconhecido
                    var p = SiteTexto.parte(cofre.abrir(c.conversationId()).ocultar(f.getContent()), l(a, "inicio"), l(a, "tamanho"));
                    if (p.inicio() == 0 && p.fim() == p.total()) return p.texto();
                    String fim = p.fim() < p.total()
                            ? "\n[continua: geomis__ler_arquivo_site com inicio=" + p.fim() + "]" : "\n[fim do arquivo]";
                    return f.getPath() + " · caracteres " + p.inicio() + "–" + p.fim() + " de " + p.total() + "\n\n" + p.texto() + fim;
                });
    }

    @Bean
    InternalSkill buscarNoSiteSkill(SiteService svc, CofreDeSegredos cofre) {
        return skill("buscar_no_site", "Procura um texto exato (diferencia maiúsculas) em um arquivo ou em todos os arquivos de um site. "
                        + "Devolve cada ocorrência com a posição e o contexto em volta. Use antes de editar_arquivo_site.",
                obj(props("nome", str("Site", 40), "texto", str("O que procurar, ex.: class=\"tabs-top\"", 500),
                        "caminho", str("Só neste arquivo (opcional)", 200)), "nome", "texto"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    String texto = s(a, "texto");
                    if (texto == null || texto.isEmpty()) return "Informe o texto a procurar.";
                    String caminho = s(a, "caminho");
                    List<SiteFile> arquivos = caminho == null || caminho.isBlank()
                            ? svc.files(s(a, "nome")) : List.of(svc.readFile(s(a, "nome"), caminho));
                    var mascara = cofre.abrir(c.conversationId());
                    var busca = new SiteTexto.Busca(texto);
                    for (SiteFile f : arquivos) busca.arquivo(f.getPath(), mascara.ocultar(f.getContent()));
                    return busca.resultado();
                });
    }

    @Bean
    InternalSkill salvarArquivoSiteSkill(SiteService svc) {
        return skill("salvar_arquivo_site", "Cria ou substitui um arquivo de um site estático (html, css, js, json, svg, txt, md). "
                        + "Não há servidor: tudo roda no navegador. Imagens: use SVG ou URLs externas. Para mudar parte de um arquivo "
                        + "que já existe, use editar_arquivo_site em vez de reescrever o arquivo.",
                obj(props("nome", str("Site", 40), "caminho", str("Ex.: index.html, css/estilo.css", 200),
                        "conteudo", str("Conteúdo completo do arquivo", 524288)), "nome", "caminho", "conteudo"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    var g = svc.save(s(a, "nome"), s(a, "caminho"), s(a, "conteudo"));
                    String resposta = "Salvo: " + g.arquivo().getPath() + " no site " + s(a, "nome") + ".";
                    // mais de 30% menor: provável reescrita que esqueceu pedaços
                    if ((g.antes() - g.depois()) * 10L > g.antes() * 3L) {
                        resposta += "\nATENÇÃO: o arquivo encolheu " + Math.round((g.antes() - g.depois()) * 100.0 / g.antes())
                                + "% (de " + g.antes() + " para " + g.depois() + " caracteres). Confira se não sumiu conteúdo. "
                                + "A versão anterior está guardada: versoes_arquivo_site e restaurar_arquivo_site.";
                    }
                    return resposta;
                });
    }

    @Bean
    InternalSkill editarArquivoSiteSkill(SiteService svc) {
        return skill("editar_arquivo_site", "Edita parte de um arquivo de site por busca e substituição exata. As edições são aplicadas "
                        + "em ordem, tudo ou nada: cada trecho_atual precisa aparecer exatamente uma vez no arquivo (copie como está, "
                        + "com espaços e quebras de linha).",
                obj(props("nome", str("Site", 40), "caminho", str("Ex.: index.html", 200),
                        "edicoes", Map.of("type", "array", "minItems", 1, "maxItems", SiteTexto.MAX_EDICOES,
                                "items", obj(props("trecho_atual", str("Texto exato que está no arquivo", 524288),
                                        "trecho_novo", str("Texto que entra no lugar (vazio apaga)", 524288)),
                                        "trecho_atual", "trecho_novo"))), "nome", "caminho", "edicoes"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    List<SiteTexto.Edicao> edicoes = new ArrayList<>();
                    if (a.get("edicoes") instanceof List<?> lista) {
                        for (Object o : lista) {
                            Map<?, ?> m = o instanceof Map<?, ?> x ? x : Map.of();
                            edicoes.add(new SiteTexto.Edicao(m.get("trecho_atual") instanceof String v ? v : null,
                                    m.get("trecho_novo") instanceof String v ? v : null));
                        }
                    }
                    var g = svc.editFile(s(a, "nome"), s(a, "caminho"), edicoes);
                    return "Editado: " + g.arquivo().getPath() + " no site " + s(a, "nome") + " (" + edicoes.size()
                            + " edição(ões)). Tamanho antes: " + g.antes() + ", depois: " + g.depois() + " caracteres.";
                });
    }

    @Bean
    InternalSkill versoesArquivoSiteSkill(SiteService svc) {
        return skill("versoes_arquivo_site", "Lista as versões anteriores guardadas de um arquivo de site (até 20), da mais nova para a mais antiga.",
                obj(props("nome", str("Site", 40), "caminho", str("Ex.: index.html", 200)), "nome", "caminho"),
                ToolPolicy.ALLOW, false, (a, c) -> {
                    var lista = svc.versions(s(a, "nome"), s(a, "caminho"));
                    if (lista.isEmpty()) return "Sem versões anteriores.";
                    StringBuilder sb = new StringBuilder();
                    for (var v : lista) {
                        sb.append("versão ").append(v.getId()).append(" | substituída em ")
                                .append(v.getCreatedAt().atZoneSameInstant(Recorrencia.FUSO).format(DT))
                                .append(" | ").append(v.getSize()).append(" caracteres\n");
                    }
                    return sb.toString().trim();
                });
    }

    @Bean
    InternalSkill restaurarArquivoSiteSkill(SiteService svc) {
        return skill("restaurar_arquivo_site", "Restaura uma versão anterior de um arquivo de site (use versoes_arquivo_site para ver os ids). "
                        + "O conteúdo atual vira mais uma versão.",
                obj(props("nome", str("Site", 40), "caminho", str("Ex.: index.html", 200), "versao", integer("Id da versão")),
                        "nome", "caminho", "versao"),
                ToolPolicy.ASK, false, (a, c) -> {
                    var g = svc.restoreVersion(s(a, "nome"), s(a, "caminho"), l(a, "versao"));
                    return "Restaurado: " + g.arquivo().getPath() + ". Tamanho antes: " + g.antes() + ", depois: " + g.depois() + " caracteres.";
                });
    }

    @Bean
    InternalSkill apagarArquivoSiteSkill(SiteService svc) {
        return skill("apagar_arquivo_site", "Apaga um arquivo de um site.",
                obj(props("nome", str("Site", 40), "caminho", str("Arquivo", 200)), "nome", "caminho"), ToolPolicy.ASK, true,
                (a, c) -> {
                    svc.deleteFile(s(a, "nome"), s(a, "caminho"));
                    return "Arquivo apagado.";
                });
    }

    @Bean
    InternalSkill salvarVersaoSiteSkill(SiteService svc) {
        return skill("salvar_versao_site", "Salva a versão atual do site no GitHub (branch de sites do monorepo).",
                obj(props("nome", str("Site", 40), "mensagem", str("Resumo da mudança", 150)), "nome"), ToolPolicy.ALLOW, false,
                (a, c) -> "Versão salva: commit " + svc.saveVersion(s(a, "nome"), s(a, "mensagem")).substring(0, 7));
    }
}
