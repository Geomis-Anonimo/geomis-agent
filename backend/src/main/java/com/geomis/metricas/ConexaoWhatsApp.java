package com.geomis.metricas;

import com.geomis.config.GeomisProperties;
import com.geomis.whatsapp.EvolutionClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Estado da conexão do número principal (o do admin) na Evolution (REGRAS.md 22.7). Os números dos outros usuários
 * ficam de fora: desconectar o próprio celular não é problema de infraestrutura.
 */
@Component
public class ConexaoWhatsApp {
    private final EvolutionClient evolution;
    private final String instancia;
    private final boolean configurada;

    public ConexaoWhatsApp(EvolutionClient evolution, GeomisProperties props) {
        this.evolution = evolution;
        var cfg = props.evolution();
        this.instancia = cfg.instance();
        this.configurada = tem(cfg.url()) && tem(cfg.apiKey()) && tem(cfg.instance());
    }

    private static boolean tem(String s) {
        return s != null && !s.isBlank();
    }

    /** Vazio quando não há como checar (Evolution não configurada). Sem resposta em 5 s conta como desconectado. */
    public Optional<Boolean> ler() {
        if (!configurada) return Optional.empty();
        try {
            String estado = CompletableFuture.supplyAsync(() -> evolution.connectionState(instancia)).get(5, TimeUnit.SECONDS);
            return Optional.of("open".equals(estado));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException | TimeoutException e) {
            return Optional.of(false);
        }
    }
}
