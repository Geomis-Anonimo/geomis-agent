package com.geomis.metricas;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

/** SQL do módulo Métricas num Postgres de verdade (agregação por hora, isolamento por dono, faixa normal, retenção). Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class MetricasBancoTest {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()).locations("classpath:db/migration").load().migrate();
            jdbc = new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        }
    }

    @BeforeEach
    void limpa() {
        for (String t : new String[]{"metrica_ia_uso", "metrica_ia_hora", "metrica_amostra", "metrica_agregado", "metrica_preco", "metrica_config"}) jdbc.update("DELETE FROM " + t);
    }

    private static UsoIa uso(String owner, String status, long in, long out, Double custo, Instant quando) {
        return new UsoIa(owner, "openai", "gpt-4o", "chat", in, out, 50, status, custo, custo == null ? "sem_preco" : "estimado", quando);
    }

    @Test
    void somaNaMesmaHoraEIsolaPorDono() {
        var store = new JdbcUsoIaStore(jdbc);
        Instant h = Instant.now().truncatedTo(ChronoUnit.HOURS);
        store.gravar(uso("ana@x.com", "ok", 100, 50, 0.5, h.plusSeconds(60)));
        store.gravar(uso("ana@x.com", "erro", 10, 0, null, h.plusSeconds(120)));
        store.gravar(uso("bia@x.com", "ok", 9999, 1, 1.0, h.plusSeconds(60)));
        var ana = store.horas("ana@x.com", h.minusSeconds(3600), null);
        assertEquals(1, ana.size());
        assertEquals(2, ana.get(0).chamadas());
        assertEquals(1, ana.get(0).erros());
        assertEquals(110, ana.get(0).tokensIn());
        assertEquals(0.5, ana.get(0).custoUsd(), 1e-9);
        assertEquals(1, store.horas("bia@x.com", h.minusSeconds(3600), "openai").size());
        assertTrue(store.horas("bia@x.com", h.minusSeconds(3600), "gemini").isEmpty());
        assertTrue(store.horas("carla@x.com", h.minusSeconds(3600), null).isEmpty());
        assertEquals(2, store.chamadasDesde("ana@x.com", h));
    }

    @Test
    void retencaoApagaBrutoAntigoEMantemOAgregadoDeUmAno() {
        var store = new JdbcUsoIaStore(jdbc);
        Instant agora = Instant.now();
        store.gravar(uso("ana@x.com", "ok", 1, 1, null, agora.minus(10, ChronoUnit.DAYS)));
        store.gravar(uso("ana@x.com", "ok", 1, 1, null, agora));
        var c = Retencao.cortes(agora, 7, 30, 365);
        store.apagar(c.bruto(), c.hora());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM metrica_ia_uso", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM metrica_ia_hora", Integer.class));
        store.apagar(agora.plus(1, ChronoUnit.DAYS), agora.plus(1, ChronoUnit.DAYS));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM metrica_ia_hora", Integer.class));
    }

    @Test
    void infraAgregaPorMinutoEHoraECalculaAFaixaDoMesmoDiaEHora() {
        var infra = new InfraStore(jdbc);
        Instant t = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        infra.gravar("servidor.cpu", t, 10);
        infra.gravar("servidor.cpu", t.plusSeconds(20), 20);
        assertEquals(1, infra.pontos("servidor.cpu", t.minusSeconds(60), false).size());
        assertEquals(15, infra.pontos("servidor.cpu", t.minusSeconds(60), false).get(0).valor(), 1e-9);
        var horas = infra.horas("servidor.cpu", t.minus(28, ChronoUnit.DAYS));
        assertEquals(1, horas.size());
        assertEquals(2, horas.get(0).n());
        assertEquals(30, horas.get(0).soma(), 1e-9);
        assertEquals(500, horas.get(0).somaQuad(), 1e-9);
        assertTrue(infra.primeiraHora("servidor.cpu").isPresent());
        assertEquals(20, infra.ultimo("servidor.cpu", t.minusSeconds(60)).orElseThrow().valor());
    }

    @Test
    void retencaoDaInfraSegueOsTresCortes() {
        var infra = new InfraStore(jdbc);
        Instant agora = Instant.now();
        infra.gravar("s", agora.minus(40, ChronoUnit.DAYS), 1); // bruto, minuto e hora antigos: só a hora sobrevive
        infra.gravar("s", agora, 1);
        infra.apagar(Retencao.cortes(agora, 7, 30, 365));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM metrica_amostra", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM metrica_agregado WHERE nivel = 'MIN'", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM metrica_agregado WHERE nivel = 'HORA'", Integer.class));
    }

    @Test
    void precosEParametrosViramLinhaUnica() {
        var precos = new PrecoService(jdbc);
        precos.salvar("GPT-4o", 2.5, 10);
        precos.salvar("gpt-4o", 3, 12);
        assertEquals(1, precos.lista().size());
        assertEquals(3, precos.lista().get(0).entradaMi());
        precos.remover("gpt-4o");
        assertTrue(precos.lista().isEmpty());
        var cfg = new MetricasConfig(jdbc);
        assertEquals(3, cfg.num("sigmas"));
        cfg.salvar(java.util.Map.of("sigmas", "4"));
        assertEquals(4, cfg.num("sigmas"));
        assertThrows(com.geomis.common.BusinessException.class, () -> cfg.salvar(java.util.Map.of("sigmas", "99")));
        assertThrows(com.geomis.common.BusinessException.class, () -> cfg.salvar(java.util.Map.of("invasor", "1")));
    }

    @Test
    void sondasLeemTodasAsSeriesDoBanco() {
        var infra = new InfraStore(jdbc);
        var cfg = new MetricasConfig(jdbc);
        var store = new JdbcUsoIaStore(jdbc);
        var anomalias = new AnomaliaService(jdbc, infra, cfg, null, null, null);
        var conexao = org.mockito.Mockito.mock(ConexaoWhatsApp.class);
        org.mockito.Mockito.when(conexao.ler()).thenReturn(java.util.Optional.of(true));
        new Sondas(jdbc, infra, new RequestStats(), new MetricasColetor(store, new PrecoService(jdbc)), anomalias, cfg, store,
                new SaudeSistema(jdbc.getDataSource()), conexao).coletar();
        for (String serie : new String[]{"db.conexoes", "db.queries_lentas", "db.tamanho_mb", "mcp.chamadas", "mcp.erros", "mcp.aprovacoes_pendentes",
                "whatsapp.mensagens", "whatsapp.falhas_envio", "lembretes.disparos", "lembretes.falhas", "evolucoes.abertas", "evolucoes.falhas",
                "app.req_min", "ia.chamadas_min", "servidor.memoria", "api.saude", "db.saude", "whatsapp.conexao"}) {
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM metrica_amostra WHERE serie = ?", Integer.class, serie), serie);
        }
    }

    @Test
    void anomaliaAbreFechaEViraTarefaSemAvisarEmDobro() {
        var infra = new InfraStore(jdbc);
        var cfg = new MetricasConfig(jdbc);
        cfg.salvar(java.util.Map.of("minutos", "1"));
        var svc = new AnomaliaService(jdbc, infra, cfg, null, null, org.mockito.Mockito.mock(com.geomis.config.GeomisProperties.class));
        Instant t0 = Instant.now();
        // sem histórico: valem os limites fixos (CPU > 90)
        svc.avaliar(t0, java.util.Map.of("servidor.cpu", 95.0));
        assertEquals(0, svc.abertas());
        svc.avaliar(t0.plusSeconds(61), java.util.Map.of("servidor.cpu", 96.0));
        assertEquals(1, svc.abertas());
        var a = svc.listar("ativas").get(0);
        assertEquals("limite", a.base());
        assertEquals("critico", a.severidade());
        svc.silenciar(a.id());
        assertNotNull(svc.listar("ativas").get(0).silenciadaAte());
        svc.avaliar(t0.plusSeconds(120), java.util.Map.of("servidor.cpu", 10.0));
        assertEquals("observando", svc.listar("ativas").get(0).estado());
        svc.avaliar(t0.plusSeconds(120 + 301), java.util.Map.of("servidor.cpu", 10.0));
        assertEquals(1, svc.listar("resolvidas").size());
        assertTrue(svc.listar("ativas").isEmpty());
        assertEquals(1, svc.emAprendizado(t0).stream().filter("servidor.cpu"::equals).count());
    }
}
