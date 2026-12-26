package com.geomis.limpeza;

import com.geomis.agent.ExclusaoDeConversa;
import com.geomis.common.BusinessException;
import com.geomis.metricas.MetricasConfig;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Job de limpeza (REGRAS.md 25) num Postgres de verdade. Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class LimpezaBancoTest {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()).locations("classpath:db/migration").load().migrate();
            jdbc = new JdbcTemplate(fonte());
        }
    }

    static DriverManagerDataSource fonte() {
        return new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
    }

    static final String DONO = "dono@teste.com";
    final LimpezaAviso aviso = mock(LimpezaAviso.class);
    LimpezaConfig config;

    @BeforeEach
    void limpa() {
        jdbc.execute("TRUNCATE limpeza_config, limpeza_rodada, tool_event, tool_approval, monitor_alert, monitor_rule, notificacao, "
                + "metrica_agregado, metrica_ia_hora, metrica_anomalia, agent_conversation, conversation_message, agent_attachment, "
                + "agent_image, agent_scheduled_message, k8s_auditoria, evolucao_mensagem, evolucao_pedido, doc_node, doc_versao, tarefa, squad, lembrete, lembrete_disparo CASCADE");
        config = new LimpezaConfig(jdbc);
    }

    LimpezaService servico(JdbcTemplate j, int lote) {
        return new LimpezaService(j, config, new MetricasConfig(jdbc), new ExclusaoDeConversa(jdbc), aviso, lote, 0);
    }

    static Timestamp ha(int dias) {
        return Timestamp.from(Instant.now().minus(dias, ChronoUnit.DAYS));
    }

    static void evento(String conversa, int dias) {
        jdbc.update("INSERT INTO tool_event (conversation_id, tool_key, status, owner, created_at) VALUES (?, 'x', 'ok', ?, ?)",
                conversa, DONO, ha(dias));
    }

    static int total(String tabela) {
        return jdbc.queryForObject("SELECT count(*) FROM " + tabela, Integer.class);
    }

    static long linhas(LimpezaService.Rodada r, String item) {
        return r.itens().stream().filter(i -> i.item().equals(item)).findFirst().orElseThrow().linhas();
    }

    static void conversa(String id, Integer ultimaHaDias, Integer arquivadaHaDias) {
        jdbc.update("INSERT INTO agent_conversation (conversation_id, provider, model_alias, owner, last_message_at) "
                + "VALUES (?, 'claude', 'sonnet', ?, ?)", id, DONO, ultimaHaDias == null ? null : ha(ultimaHaDias));
        if (arquivadaHaDias != null) arquivo(id, DONO, arquivadaHaDias);
        jdbc.update("INSERT INTO conversation_message (conversation_id, role, content, author) VALUES (?, 'user', 'oi', ?)", id, DONO);
    }

    static void arquivo(String id, String email, int haDias) {
        jdbc.update("INSERT INTO agent_conversation_usuario (conversation_id, email, archived_at) VALUES (?, ?, ?)", id, email, ha(haDias));
    }

    void dadosDeLogEMetricas() {
        evento("c", 91);
        evento("c", 89);
        jdbc.update("INSERT INTO tool_approval (conversation_id, tool_key, args_json, status, owner, expires_at, decided_at) "
                + "VALUES ('c', 'x', '{}', 'denied', ?, ?, ?), ('c', 'x', '{}', 'pending', ?, ?, NULL), "
                + "('c', 'x', '{}', 'approved', ?, ?, ?)", DONO, ha(366), ha(366), DONO, ha(366), DONO, ha(364), ha(364));
        for (int d : new int[]{181, 179}) {
            jdbc.update("INSERT INTO metrica_agregado (serie, nivel, bucket, n, soma, soma_quad, maximo) VALUES ('s', 'HORA', ?, 1, 1, 1, 1)", ha(d));
            jdbc.update("INSERT INTO metrica_ia_hora (owner, provedor, modelo, origem, hora) VALUES (?, 'openai', 'm', 'chat', ?)", DONO, ha(d));
            jdbc.update("INSERT INTO metrica_anomalia (serie, no, severidade, estado, valor, base, resolvida_em) "
                    + "VALUES ('s', 'api', 'aviso', 'resolvida', 1, 'faixa', ?)", ha(d));
            jdbc.update("INSERT INTO limpeza_rodada (origem, simulado, inicio, fim) VALUES ('manual', true, ?, ?)", ha(d), ha(d));
        }
        jdbc.update("INSERT INTO metrica_anomalia (serie, no, severidade, estado, valor, base, inicio) "
                + "VALUES ('s', 'api', 'aviso', 'aberta', 1, 'faixa', ?)", ha(400));
    }

    @Test
    void nasceEmSimulacaoEContaSemApagar() {
        dadosDeLogEMetricas();
        assertTrue(config.simulacao());
        var r = servico(jdbc, 100).executar("manual", config.simulacao());
        assertEquals(1, linhas(r, "tool_event"));
        assertEquals(1, linhas(r, "tool_approval"));
        assertEquals(1, linhas(r, "metrica_agregado"));
        assertEquals(1, linhas(r, "metrica_ia_hora"));
        assertEquals(1, linhas(r, "metrica_anomalia"));
        assertEquals(2, total("tool_event"));
        assertEquals(2, total("metrica_ia_hora"));
        assertEquals(3, total("metrica_anomalia"));
        assertTrue(r.itens().stream().allMatch(i -> i.erro() == null));
        verifyNoInteractions(aviso);
    }

    @Test
    void apagaLogsCom90DiasEMetricasCom180() {
        dadosDeLogEMetricas();
        config.salvar(Map.of("dry_run", "false"));
        var r = servico(jdbc, 100).executar("manual", config.simulacao());
        assertFalse(r.simulado());
        assertEquals(1, total("tool_event"));
        assertEquals(2, total("tool_approval"), "a pendente e a de menos de 365 dias ficam");
        assertEquals(1, total("metrica_agregado"));
        assertEquals(1, total("metrica_ia_hora"));
        assertEquals(2, total("metrica_anomalia"), "a aberta e a recente ficam");
        assertEquals(2, total("limpeza_rodada"), "a recente e a de agora");
        assertEquals(r.itens().size(), total("limpeza_execucao"));
    }

    @Test
    void diasSaoConfiguraveisPorTabelaEMetricaTemTetoDe180() {
        evento("c", 40);
        config.salvar(Map.of("dry_run", "false", "dias_tool_event", "30"));
        servico(jdbc, 100).executar("manual", false);
        assertEquals(0, total("tool_event"));
        assertThrows(BusinessException.class, () -> config.salvar(Map.of("dias_metrica_anomalia", "181")));
        assertThrows(BusinessException.class, () -> config.salvar(Map.of("dias_tool_event", "1")));
        assertThrows(BusinessException.class, () -> new MetricasConfig(jdbc).salvar(Map.of("ret_hora_dias", "365")));
    }

    @Test
    void apagaEmLotes() {
        for (int i = 0; i < 10; i++) evento("c", 100);
        JdbcTemplate espiao = spy(new JdbcTemplate(fonte()));
        var r = servico(espiao, 3).executar("manual", false);
        assertEquals(10, linhas(r, "tool_event"));
        assertEquals(0, total("tool_event"));
        verify(espiao, times(4)).update(startsWith("DELETE FROM tool_event"), any(Object.class));
    }

    private static String startsWith(String s) {
        return org.mockito.ArgumentMatchers.startsWith(s);
    }

    @Test
    void falhaNoMeioNaoPerdeNadaEAProximaContinua() {
        for (int i = 0; i < 10; i++) evento("c", 100);
        JdbcTemplate quebra = spy(new JdbcTemplate(fonte()));
        int[] lotes = {0};
        doAnswer(i -> {
            if (++lotes[0] == 3) throw new IllegalStateException("caiu");
            return i.callRealMethod();
        }).when(quebra).update(startsWith("DELETE FROM tool_event"), any(Object.class));
        var r = servico(quebra, 3).executar("manual", false);
        assertEquals(6, linhas(r, "tool_event"));
        assertEquals("IllegalStateException", r.itens().get(0).erro());
        assertEquals(4, total("tool_event"));
        verify(aviso).falhou(List.of("tool_event"));

        var depois = servico(jdbc, 3).executar("manual", false);
        assertEquals(4, linhas(depois, "tool_event"));
        assertEquals(0, total("tool_event"));
    }

    @Test
    void conversasSoPorIdadeQuandoLigadoEArquivadasIgnoradasPorPadrao() {
        conversa("velha", 500, null);
        conversa("arquivada", 500, 400);
        conversa("nova", 1, null);
        arquivo("nova", "outra@teste.com", 400); // arquivo de participante não conta para a retenção
        servico(jdbc, 100).executar("manual", false);
        assertEquals(3, total("agent_conversation"), "desligado por padrão");

        config.salvar(Map.of("ativas_dias", "365"));
        var sim = servico(jdbc, 100).executar("manual", true);
        assertEquals(1, linhas(sim, "conversas ativas"));
        assertEquals(3, total("agent_conversation"));
        servico(jdbc, 100).executar("manual", false);
        assertEquals(List.of("arquivada", "nova"), jdbc.queryForList("SELECT conversation_id FROM agent_conversation ORDER BY 1", String.class));

        config.salvar(Map.of("arquivadas_dias", "365"));
        servico(jdbc, 100).executar("manual", false);
        assertEquals(List.of("nova"), jdbc.queryForList("SELECT conversation_id FROM agent_conversation", String.class));
        assertEquals(1, total("conversation_message"));
    }

    @Test
    void excluirLevaTudoDaConversaESoDela() {
        conversa("a", 1, null);
        conversa("b", 1, null);
        UUID ligado = anexo(), antigo = anexo(), outro = anexo();
        jdbc.update("UPDATE agent_attachment SET conversation_id = 'a' WHERE id = ?", ligado);
        jdbc.update("UPDATE conversation_message SET content = ? WHERE conversation_id = 'a'", "veja\n📎 x · 1 caracteres · anexo " + antigo);
        jdbc.update("INSERT INTO agent_image (id, owner, nome, mime, bytes, dados, conversation_id) VALUES (?, ?, 'i', 'image/png', 1, ''::bytea, 'a')",
                UUID.randomUUID(), DONO);
        evento("a", 1);
        evento("b", 1);
        jdbc.update("UPDATE tool_event SET args_summary = 'conteudo', result_summary = 'conteudo', model = 'm'");
        jdbc.update("INSERT INTO tool_approval (conversation_id, tool_key, args_json, result_summary, status, owner, expires_at) "
                + "VALUES ('a', 'x', '{\"t\":\"conteudo\"}', 'conteudo', 'pending', ?, now())", DONO);
        jdbc.update("INSERT INTO secret_vault (conversation_id, numero, hash, valor) VALUES ('a', 1, repeat('a', 64), 'x')");
        jdbc.update("INSERT INTO agent_scheduled_message (chat_jid, chat_name, text, send_at, status, conversation_id, owner) "
                + "VALUES ('j', 'n', 't', now(), 'pending', 'a', ?), ('j', 'n', 't', now(), 'sent', 'a', ?)", DONO, DONO);

        new ExclusaoDeConversa(jdbc).excluir("a");

        assertEquals(1, total("agent_conversation"));
        assertEquals(1, total("conversation_message"));
        // chamadas e aprovações ficam só como metadados
        assertEquals(2, total("tool_event"));
        assertEquals(Map.of("tool_key", "x", "owner", DONO, "status", "ok"), jdbc.queryForMap(
                "SELECT tool_key, owner, status FROM tool_event WHERE conversation_id IS NULL AND args_summary IS NULL "
                        + "AND result_summary IS NULL AND model IS NULL AND created_at IS NOT NULL"));
        assertEquals(Map.of("args_json", "{}", "status", "expired"), jdbc.queryForMap(
                "SELECT args_json, status FROM tool_approval WHERE conversation_id IS NULL AND result_summary IS NULL"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM tool_event WHERE conversation_id = 'b' AND args_summary = 'conteudo'", Integer.class));
        assertEquals(0, total("secret_vault"));
        assertEquals(0, total("agent_image"));
        assertEquals(List.of(outro), jdbc.queryForList("SELECT id FROM agent_attachment", UUID.class));
        assertEquals(1, total("agent_scheduled_message"), "o envio ainda pendente fica");
    }

    static UUID anexo() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_attachment (id, owner, nome, tipo, chars, texto) VALUES (?, ?, 'x', 'txt', 1, 'x')", id, DONO);
        return id;
    }

    @Test
    void enviosAgendadosSoEnviadosOuCanceladosSaem() {
        for (String status : new String[]{"pending", "sent", "canceled", "failed"}) {
            jdbc.update("INSERT INTO agent_scheduled_message (chat_jid, chat_name, text, send_at, status, owner) VALUES ('j', 'n', 't', ?, ?, ?)",
                    ha(91), status, DONO);
        }
        jdbc.update("INSERT INTO agent_scheduled_message (chat_jid, chat_name, text, send_at, status, sent_at, owner) "
                + "VALUES ('j', 'n', 't', ?, 'sent', ?, ?)", ha(91), ha(1), DONO);
        var r = servico(jdbc, 100).executar("manual", false);
        assertEquals(2, linhas(r, "agent_scheduled_message"));
        assertEquals(List.of("failed", "pending", "sent"),
                jdbc.queryForList("SELECT status FROM agent_scheduled_message ORDER BY status", String.class));
    }

    @Test
    void auditoriaEEvolucoesGuardam365DiasEEvolucoesPodemNuncaSair() {
        UUID pedido = UUID.randomUUID();
        jdbc.update("INSERT INTO evolucao_pedido (id, owner, titulo, branch, status) VALUES (?, ?, 't', 'b', 'APROVADO')", pedido, DONO);
        for (int d : new int[]{366, 364}) {
            jdbc.update("INSERT INTO k8s_auditoria (owner, quem, origem, acao, em) VALUES (?, ?, 'painel', 'x', ?)", DONO, DONO, ha(d));
            jdbc.update("INSERT INTO evolucao_mensagem (pedido_id, autor, texto, criado_em) VALUES (?, 'admin', 't', ?)", pedido, ha(d));
        }
        config.salvar(Map.of("dias_evolucao_mensagem", "0"));
        var r = servico(jdbc, 100).executar("manual", false);
        assertEquals(1, linhas(r, "k8s_auditoria"));
        assertEquals(2, total("evolucao_mensagem"), "0 = nunca apagar");
        assertTrue(r.itens().stream().noneMatch(i -> i.item().equals("evolucao_mensagem")));

        config.salvar(Map.of("dias_evolucao_mensagem", "365"));
        servico(jdbc, 100).executar("manual", false);
        assertEquals(1, total("evolucao_mensagem"));
        assertThrows(BusinessException.class, () -> config.salvar(Map.of("dias_k8s_auditoria", "0")));
        assertThrows(BusinessException.class, () -> config.salvar(Map.of("dias_evolucao_mensagem", "3")));
    }

    @Test
    void noticiaFavoritaNuncaEApagadaPeloJob() {
        jdbc.execute("TRUNCATE noticia CASCADE");
        Long fonte = jdbc.queryForObject("SELECT min(id) FROM noticia_fonte", Long.class);
        Long noticia = jdbc.queryForObject("INSERT INTO noticia (fonte_id, chave, titulo, link, publicada_em, coletada_em) "
                + "VALUES (?, 'k', 't', 'https://exemplo.test', ?, ?) RETURNING id", Long.class, fonte, ha(2000), ha(2000));
        jdbc.update("INSERT INTO noticia_estado (owner, noticia_id, favorita) VALUES (?, ?, true)", DONO, noticia);
        config.salvar(Map.of("ativas_dias", "1", "arquivadas_dias", "1"));

        servico(jdbc, 100).executar("manual", false);

        assertEquals(1, total("noticia"));
        assertEquals(1, total("noticia_estado"));
        assertThrows(IllegalStateException.class, () -> Catalogo.conferir("noticia"));
    }

    @Test
    void tabelasProtegidasFicamIntactas() {
        jdbc.update("INSERT INTO doc_node (path, is_folder, owner, updated_at) VALUES ('a.md', false, ?, ?)", DONO, ha(2000));
        jdbc.update("INSERT INTO doc_versao (path, content, owner, created_at) VALUES ('a.md', 'v', ?, ?)", DONO, ha(2000));
        jdbc.update("INSERT INTO squad (slug, nome, owner) VALUES ('g', 'G', ?)", DONO);
        jdbc.update("INSERT INTO lembrete (titulo, rec_tipo, rec_hora, owner, criado_em) VALUES ('l', 'DIARIA', '09:00', ?, ?)", DONO, ha(2000));
        jdbc.update("INSERT INTO monitor_rule (chat_jid, chat_name, is_group, owner, active, created_at) VALUES ('j', 'n', true, ?, false, ?)", DONO, ha(2000));
        config.salvar(Map.of("ativas_dias", "1", "arquivadas_dias", "1"));
        var antes = contagens();

        var r = servico(jdbc, 100).executar("manual", false);

        assertEquals(antes, contagens());
        assertTrue(r.itens().stream().noneMatch(i -> Catalogo.PROTEGIDAS.contains(i.item())));
    }

    static Map<String, Integer> contagens() {
        Map<String, Integer> m = new java.util.TreeMap<>();
        for (String t : Catalogo.PROTEGIDAS) {
            if (!t.equals("flyway_schema_history")) m.put(t, total(t));
        }
        return m;
    }

    @Test
    void aTravaRecusaTabelaProtegidaENenhumaRegraOuCascataAAlcanca() {
        for (Catalogo.Regra r : Catalogo.REGRAS) assertFalse(Catalogo.PROTEGIDAS.contains(r.tabela()), r.tabela());
        for (String t : Catalogo.PROTEGIDAS) assertThrows(IllegalStateException.class, () -> Catalogo.conferir(t), t);
        assertThrows(IllegalStateException.class, () -> Catalogo.conferir("tabela_qualquer"));
        // apagar numa tabela limpa nunca pode levar por cascata uma protegida
        var limpas = new java.util.HashSet<>(Catalogo.REGRAS.stream().map(Catalogo.Regra::tabela).toList());
        limpas.add("agent_conversation");
        jdbc.query("SELECT conrelid::regclass::text, confrelid::regclass::text FROM pg_constraint WHERE contype = 'f' AND confdeltype = 'c'", rs -> {
            if (limpas.contains(rs.getString(2))) assertFalse(Catalogo.PROTEGIDAS.contains(rs.getString(1)), rs.getString(1));
        });
    }

    @Test
    void todaTabelaDoBancoEstaNoInventario() {
        var linhas = servico(jdbc, 100).inventario();
        var semClasse = linhas.stream().filter(l -> l.classe().equals("Sem classificação")).map(LimpezaService.Linha::tabela).toList();
        assertEquals(List.of(), semClasse);
        assertEquals(Catalogo.INVENTARIO.size(), linhas.size(), "inventário com tabela que não existe");
    }

    @Test
    void rodaUmaVezPorDiaDepoisDoHorarioERefazSeCaiuNoMeio() {
        var s = servico(jdbc, 100);
        Instant antes = java.time.LocalDate.now(ZoneId.of("America/Sao_Paulo")).atTime(3, 0).atZone(ZoneId.of("America/Sao_Paulo")).toInstant();
        assertFalse(s.devida(antes));
        Instant depois = antes.plus(1, ChronoUnit.HOURS);
        assertTrue(s.devida(depois));
        jdbc.update("INSERT INTO limpeza_rodada (origem, simulado, inicio) VALUES ('agendada', true, ?)", Timestamp.from(depois));
        assertTrue(s.devida(depois), "incompleta é refeita");
        jdbc.update("UPDATE limpeza_rodada SET fim = now()");
        assertFalse(s.devida(depois));
        config.salvar(Map.of("hora", "05:00"));
        assertFalse(s.devida(depois));
    }
}
