package com.geomis.metricas;

import com.geomis.config.GeomisProperties;
import com.geomis.notify.NotificationService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Parada, fechamento, gravidade e avisos num Postgres de verdade. Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class ParadaGravidadeBancoTest {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()).locations("classpath:db/migration").load().migrate();
            jdbc = new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        }
    }

    /** Sexta, 18/12/2026, 14h em São Paulo. */
    private static final Instant SEXTA_14H = Instant.parse("2026-12-18T17:00:00Z");
    private static final Instant SEXTA_03H = Instant.parse("2026-12-18T06:00:00Z");
    private static final Instant NATAL_14H = Instant.parse("2026-12-25T17:00:00Z");

    private NotificationService avisos;
    private AnomaliaService svc;
    private InfraStore infra;
    private MetricasConfig cfg;

    @BeforeEach
    void prepara() {
        for (String t : new String[]{"metrica_anomalia", "metrica_amostra", "metrica_agregado", "metrica_config"}) jdbc.update("DELETE FROM " + t);
        infra = new InfraStore(jdbc);
        cfg = new MetricasConfig(jdbc);
        // a parada vem desligada: os testes dela ligam
        cfg.salvar(Map.of("parada_min_requisicoes", "5", "parada_min_consultas", "5", "parada_min_whatsapp", "5"));
        avisos = mock(NotificationService.class);
        GeomisProperties props = mock(GeomisProperties.class);
        when(props.allowedEmailSet()).thenReturn(Set.of("admin@exemplo.test"));
        svc = new AnomaliaService(jdbc, infra, cfg, avisos, null, props);
    }

    private void historico(String serie, Instant quando, double valor) {
        jdbc.update("INSERT INTO metrica_agregado (serie, nivel, bucket, n, soma, soma_quad, maximo) VALUES (?,'HORA',?,120,?,?,?)",
                serie, Timestamp.from(quando.truncatedTo(ChronoUnit.HOURS)), valor * 120, valor * valor * 120, valor);
    }

    /** Três semanas do mesmo dia e hora (ou dos domingos, para o feriado) com este volume. */
    private void baseForte(String serie, Instant quando, double valor) {
        for (int s = 1; s <= 3; s++) historico(serie, quando.minus(7L * s, ChronoUnit.DAYS), valor);
    }

    /** Leituras de 30 em 30 s, de {@code de} até {@code ate} segundos depois de {@code t0}. */
    private void leituras(String serie, Instant t0, int de, int ate, double valor) {
        for (int s = de; s <= ate; s += 30) svc.avaliar(t0.plusSeconds(s), Map.of(serie, valor));
    }

    private List<NotificationService.Notice> enviados() {
        var c = ArgumentCaptor.forClass(NotificationService.Notice.class);
        verify(avisos, atLeast(0)).notifyAsync(c.capture());
        return c.getAllValues();
    }

    @Test
    void paradaDisparaComVolumeEsperadoEFechaSozinhaDepoisDeCincoMinutos() {
        baseForte("app.req_min", SEXTA_14H, 40);
        leituras("app.req_min", SEXTA_14H, 0, 150, 0);
        assertTrue(svc.listar("ativas").isEmpty()); // ainda não deu 3 minutos
        leituras("app.req_min", SEXTA_14H, 180, 240, 0);
        var a = svc.listar("ativas").get(0);
        assertEquals("critico", a.severidade());
        assertTrue(a.detalhe().parada());
        assertFalse(a.detalhe().acima());
        assertFalse(a.detalhe().baseFraca());
        assertEquals(3, a.detalhe().datas());
        assertEquals(40, a.esperado(), 1e-9);
        assertEquals(SEXTA_14H, a.inicio()); // desde o primeiro zero
        assertEquals(1, enviados().size());
        assertTrue(enviados().get(0).title().contains("parou"));

        leituras("app.req_min", SEXTA_14H, 270, 270 + 270, 40);
        assertEquals("observando", svc.listar("ativas").get(0).estado());
        leituras("app.req_min", SEXTA_14H, 570, 570, 40);
        var r = svc.listar("resolvidas").get(0);
        assertEquals(SEXTA_14H.plusSeconds(270), r.detalhe().fim());
        assertEquals(270, r.detalhe().duracaoS());
    }

    @Test
    void quedaQueNaoChegaAZeroContinuaSemAlarme() {
        baseForte("app.req_min", SEXTA_14H, 40);
        leituras("app.req_min", SEXTA_14H, 0, 900, 2);
        assertTrue(svc.listar("todas").isEmpty());
        cfg.salvar(Map.of("parada_quase_zero", "2"));
        leituras("app.req_min", SEXTA_14H, 930, 1200, 2);
        assertEquals(1, svc.abertas());
    }

    @Test
    void naoDisparaNaMadrugadaNemNoFeriado() {
        baseForte("app.req_min", SEXTA_03H, 1); // madrugada: esperado abaixo do mínimo
        leituras("app.req_min", SEXTA_03H, 0, 900, 0);
        // Natal: a base é a dos domingos, com pouco volume
        baseForte("whatsapp.recebidas_min", Instant.parse("2026-12-20T17:00:00Z"), 1);
        baseForte("whatsapp.recebidas_min", SEXTA_14H, 40);
        leituras("whatsapp.recebidas_min", NATAL_14H, 0, 900, 0);
        assertTrue(svc.listar("todas").isEmpty());
    }

    @Test
    void comBaseFracaSoDisparaEmHorarioComercialDepoisDeDezMinutos() {
        historico("db.queries_min", SEXTA_14H.minus(1, ChronoUnit.DAYS), 100); // a série já teve movimento
        leituras("db.queries_min", SEXTA_14H, 0, 570, 0);
        assertTrue(svc.listar("todas").isEmpty());
        leituras("db.queries_min", SEXTA_14H, 600, 630, 0);
        var a = svc.listar("ativas").get(0);
        assertEquals("limite", a.base());
        assertTrue(a.detalhe().baseFraca());
        assertNull(a.esperado());

        jdbc.update("DELETE FROM metrica_anomalia");
        historico("db.queries_min", NATAL_14H.minus(1, ChronoUnit.DAYS), 100);
        leituras("db.queries_min", NATAL_14H, 0, 900, 0);
        assertTrue(svc.listar("todas").isEmpty()); // feriado não é horário comercial
        // série que nunca teve movimento (WhatsApp não conectado, por exemplo) não alarma
        leituras("whatsapp.recebidas_min", SEXTA_14H.plusSeconds(1800), 0, 900, 0);
        assertTrue(svc.listar("todas").isEmpty());
    }

    @Test
    void oscilarDuranteAObservacaoReiniciaOsCincoMinutos() {
        leituras("servidor.cpu", SEXTA_14H, 0, 180, 95);
        leituras("servidor.cpu", SEXTA_14H, 210, 450, 10);
        leituras("servidor.cpu", SEXTA_14H, 480, 480, 95); // saiu de novo antes de fechar
        assertEquals("aberta", svc.listar("ativas").get(0).estado());
        leituras("servidor.cpu", SEXTA_14H, 510, 780, 10);
        assertEquals("observando", svc.listar("ativas").get(0).estado());
        leituras("servidor.cpu", SEXTA_14H, 810, 810, 10);
        assertEquals(1, svc.listar("resolvidas").size());
    }

    @Test
    void limiteFixoECriticoMesmoComFaixaQueAchaNormal() {
        baseForte("servidor.cpu", SEXTA_14H, 95);
        leituras("servidor.cpu", SEXTA_14H, 0, 180, 95);
        var a = svc.listar("ativas").get(0);
        assertEquals("critico", a.severidade());
        assertEquals("limite", a.base());
        assertNotNull(a.detalhe().faixaMax());
        assertEquals(1, enviados().size());
    }

    @Test
    void avisoNaoNotificaUmPorUmEEntraNoResumo() {
        baseForte("whatsapp.mensagens", SEXTA_14H, 20);
        baseForte("mcp.chamadas", SEXTA_14H, 20);
        for (int s = 0; s <= 600; s += 30) svc.avaliar(SEXTA_14H.plusSeconds(s), Map.of("whatsapp.mensagens", 200.0, "mcp.chamadas", 200.0));
        assertEquals(2, svc.abertas());
        assertTrue(svc.listar("ativas").stream().allMatch(a -> "aviso".equals(a.severidade())));
        assertTrue(enviados().isEmpty());
        svc.avaliar(SEXTA_14H.plus(6, ChronoUnit.HOURS).plusSeconds(60), Map.of());
        assertEquals(1, enviados().size());
        assertTrue(enviados().get(0).title().contains("resumo de 2 avisos"));
        svc.avaliar(SEXTA_14H.plus(13, ChronoUnit.HOURS), Map.of());
        assertEquals(1, enviados().size()); // nada novo, nada enviado
    }

    @Test
    void paradaVemDesligada() {
        jdbc.update("DELETE FROM metrica_config");
        baseForte("app.req_min", SEXTA_14H, 40);
        baseForte("db.queries_min", SEXTA_14H, 400);
        baseForte("whatsapp.recebidas_min", SEXTA_14H, 40);
        for (int s = 0; s <= 900; s += 30) {
            svc.avaliar(SEXTA_14H.plusSeconds(s), Map.of("app.req_min", 0.0, "db.queries_min", 0.0, "whatsapp.recebidas_min", 0.0));
        }
        assertTrue(svc.listar("todas").isEmpty());
    }

    @Test
    void whatsappDesconectadoPorTresMinutosECriticoEFechaAoReconectar() {
        // número nunca conectado não alarma
        leituras("whatsapp.conexao", SEXTA_14H, 0, 600, 0);
        assertTrue(svc.listar("todas").isEmpty());

        infra.gravar("whatsapp.conexao", SEXTA_14H.minusSeconds(60), 1);
        leituras("whatsapp.conexao", SEXTA_14H, 630, 780, 0);
        assertTrue(svc.listar("ativas").isEmpty()); // ainda não deu 3 minutos
        leituras("whatsapp.conexao", SEXTA_14H, 810, 840, 0);
        var a = svc.listar("ativas").get(0);
        assertEquals("critico", a.severidade());
        assertEquals("estado", a.base());
        assertEquals("desconectado", a.comparacao());
        assertEquals(1, enviados().size());
        assertTrue(enviados().get(0).title().contains("desconectado"));

        leituras("whatsapp.conexao", SEXTA_14H, 870, 1170, 1);
        assertEquals(1, svc.listar("resolvidas").size());
    }

    @Test
    void estadoDoBancoOuDaApiEmErroPorTresMinutosECritico() {
        for (int s = 0; s <= 180; s += 30) svc.avaliar(SEXTA_14H.plusSeconds(s), Map.of("db.saude", 0.0, "api.saude", 0.0));
        var ativas = svc.listar("ativas");
        assertEquals(2, ativas.size());
        assertTrue(ativas.stream().allMatch(a -> "critico".equals(a.severidade())));
        assertEquals(1, Cascata.problemasAbertos(ativas)); // banco → API: um problema
        assertEquals(1, enviados().size());
    }

    @Test
    void desvioMuitoForteNoBancoEApenasAviso() {
        baseForte("db.conexoes", SEXTA_14H, 10);
        leituras("db.conexoes", SEXTA_14H, 0, 180, 70); // muitos desvios, abaixo do limite fixo de 80
        assertEquals("aviso", svc.listar("ativas").get(0).severidade());
        assertTrue(enviados().isEmpty());
    }

    @Test
    void totalSomaTodosSemDizerDeQuem() {
        jdbc.update("DELETE FROM metrica_ia_hora");
        var store = new JdbcUsoIaStore(jdbc);
        Instant h = Instant.now().truncatedTo(ChronoUnit.HOURS);
        for (String dono : new String[]{"ana@exemplo.test", "bia@exemplo.test"}) {
            store.gravar(new UsoIa(dono, "openai", "m", "chat", 10, 5, 1, "ok", 0.5, "estimado", h));
        }
        var total = store.horasDeTodos(h.minusSeconds(3600), null);
        assertEquals(1, total.size());
        assertEquals(2, total.get(0).chamadas());
        assertEquals(20, total.get(0).tokensIn());
        assertEquals(1, store.horas("ana@exemplo.test", h.minusSeconds(3600), null).get(0).chamadas());
    }
}
