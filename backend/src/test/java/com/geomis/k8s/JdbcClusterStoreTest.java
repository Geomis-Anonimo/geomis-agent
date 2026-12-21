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
}
