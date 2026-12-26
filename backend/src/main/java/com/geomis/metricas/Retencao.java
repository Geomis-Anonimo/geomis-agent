package com.geomis.metricas;

import java.time.Duration;
import java.time.Instant;

/** Retenção (REGRAS.md 22.9): bruto 7 dias, agregado por minuto 30 dias, agregado por hora 180 dias (configuráveis). */
public final class Retencao {
    private Retencao() {}

    public record Cortes(Instant bruto, Instant minuto, Instant hora) {}

    public static Cortes cortes(Instant agora, long brutoDias, long minutoDias, long horaDias) {
        return new Cortes(agora.minus(Duration.ofDays(brutoDias)), agora.minus(Duration.ofDays(minutoDias)), agora.minus(Duration.ofDays(horaDias)));
    }
}
