package com.geomis.metricas;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Só vira anomalia quem fica fora da faixa por tempo contínuo (padrão 3 minutos). Voltou ao normal: zera. */
public final class Persistencia {
    private final Map<String, Instant> foraDesde = new HashMap<>();

    /** Registra a leitura e diz se a série já está fora há pelo menos {@code minimo}. */
    public synchronized boolean confirmada(String serie, boolean fora, Instant agora, Duration minimo) {
        if (!fora) {
            foraDesde.remove(serie);
            return false;
        }
        Instant desde = foraDesde.computeIfAbsent(serie, k -> agora);
        return !agora.isBefore(desde.plus(minimo));
    }

    /** Primeira leitura fora da sequência atual; null se a série está dentro. */
    public synchronized Instant desde(String serie) {
        return foraDesde.get(serie);
    }
}
