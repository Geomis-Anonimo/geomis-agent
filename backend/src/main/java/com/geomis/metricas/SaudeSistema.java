package com.geomis.metricas;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** O banco responde? Usado pela sonda do nó Banco e pelo {@code /health} do monitor externo (REGRAS.md 22.12). */
@Component
public class SaudeSistema {
    private static final Logger log = LoggerFactory.getLogger(SaudeSistema.class);
    private static final int LIMITE_S = 5;

    private final DataSource dataSource;
    /** No máximo um teste pendurado por vez: com o banco travado, os seguintes esperam o mesmo. */
    private CompletableFuture<Boolean> emCurso;

    public SaudeSistema(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Falso se não responder a um {@code SELECT 1} em 5 s (conta também a espera por conexão no pool). */
    public boolean bancoResponde() {
        CompletableFuture<Boolean> teste;
        synchronized (this) {
            if (emCurso == null || emCurso.isDone()) emCurso = CompletableFuture.supplyAsync(this::testar);
            teste = emCurso;
        }
        try {
            return teste.get(LIMITE_S, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException e) {
            return false;
        }
    }

    private boolean testar() {
        // o teste não entra na série "Consultas por minuto"
        boolean[] ok = {false};
        ContadorConsultas.semContar(() -> {
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
                st.setQueryTimeout(LIMITE_S);
                st.execute("SELECT 1");
                ok[0] = true;
            } catch (SQLException | RuntimeException e) {
                log.warn("Banco não respondeu: {}", e.getClass().getSimpleName());
            }
        });
        return ok[0];
    }
}
