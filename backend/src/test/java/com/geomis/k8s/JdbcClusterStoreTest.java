package com.geomis.k8s;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** SQL do módulo DevOps num Postgres de verdade (isolamento por dono, token só em hash). Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class JdbcClusterStoreTest {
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
        jdbc.update("DELETE FROM k8s_auditoria");
        jdbc.update("DELETE FROM k8s_proposta");
        jdbc.update("DELETE FROM k8s_cluster");
    }

    private Cluster novo(String owner, String nome, String hash) {
        return new Cluster(null, owner, nome, "prod", "", List.of("prod"), LeituraPolicy.TIPOS, List.of(), hash, "b42", false, false, null, null, Instant.now());
    }

    @Test
    void isolaPorDonoEAchaPeloHash() {
        var store = new JdbcClusterStore(jdbc);
        Cluster a = store.criar(novo("ana@x.com", "GAC", "h1"));
        store.criar(novo("bia@x.com", "GAC", "h2"));
        assertEquals(1, store.listar("ana@x.com").size());
        assertTrue(store.porId("bia@x.com", a.id()).isEmpty());
        assertEquals("ana@x.com", store.porTokenHash("h1").orElseThrow().owner());
        assertEquals(List.of("prod"), store.porId("ana@x.com", a.id()).orElseThrow().namespaces());
        store.atualizar(a.comToken(null, null, true));
        assertTrue(store.porTokenHash("h1").isEmpty());
        assertFalse(store.remover("bia@x.com", a.id()));
        assertTrue(store.remover("ana@x.com", a.id()));
        store.auditar("ana@x.com", null, "GAC", "ana@x.com", "painel", "teste", "x");
        assertEquals(1, store.auditoria("ana@x.com", null, 10).size());
        assertTrue(store.auditoria("bia@x.com", null, 10).isEmpty());
    }

    @Test
    void permissoesDeEscritaEPropostasComUsoUnicoEUmaAbertaPorRecurso() {
        var clusters = new JdbcClusterStore(jdbc);
        Cluster c = clusters.criar(novo("ana@x.com", "GAC", "h9"));
        assertEquals(Escrita.DESLIGADA, clusters.porId("ana@x.com", c.id()).orElseThrow().escrita());
        Escrita w = new Escrita(true, List.of("prod"), List.of("reiniciar", "secret"), 7, 3);
        clusters.atualizar(c.comDados(c.nome(), c.ambiente(), "", c.namespaces(), c.tipos(), c.ips(), c.janela(), c.segredos(), w));
        assertEquals(w, clusters.porId("ana@x.com", c.id()).orElseThrow().escrita());

        var store = new JdbcPropostaStore(jdbc);
        Instant agora = Instant.now();
        Proposta nova = new Proposta(null, "ana@x.com", c.id(), "GAC", "prod", "reiniciar", "deployments", "prod", "api", "Reiniciar", "{}", "h", "1", "",
                false, "painel", "ana@x.com", "pendente", null, null, agora, agora.plusSeconds(300), null, null, null, null, null, null);
        Proposta p = store.criar(nova);
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () -> store.criar(nova));
        assertTrue(store.porId("bia@x.com", p.id()).isEmpty());
        assertFalse(store.reivindicar("bia@x.com", p.id(), "bia@x.com", "painel", agora));
        assertFalse(store.reivindicar("ana@x.com", p.id(), "ana@x.com", "painel", agora.plusSeconds(301)));
        assertTrue(store.reivindicar("ana@x.com", p.id(), "ana@x.com", "painel", agora));
        assertFalse(store.reivindicar("ana@x.com", p.id(), "ana@x.com", "painel", agora), "uso único");
        assertFalse(store.rollout(c.id() + 1, p.id(), "concluido", ""), "só a Ponte do cluster");
        assertTrue(store.rollout(c.id(), p.id(), "concluido", "1/1"));
        store.concluir(p.id(), "aplicada", "acompanhando", null);
        Proposta fim = store.porId("ana@x.com", p.id()).orElseThrow();
        assertEquals("aplicada", fim.status());
        assertEquals("concluido", fim.rollout());
        assertEquals(1, store.escritasDesde("ana@x.com", c.id(), agora.minusSeconds(3600)));
        assertEquals(1, store.listar("ana@x.com", true, 10).size());
        assertTrue(store.abertas().isEmpty());
        store.criar(nova); // encerrada, o recurso aceita outra
        store.encerrarRollouts(agora);
    }
}
