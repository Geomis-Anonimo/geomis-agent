package com.geomis.metricas;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * Contas do uso do Claude Code (assinatura), a partir dos registros locais (REGRAS.md 22.8).
 * Tudo é estimativa: a Anthropic não tem API oficial para ler a cota.
 *  - sessão de 5 h: a janela começa na primeira mensagem depois de a anterior ter acabado;
 *  - semana: desde o último reset semanal escolhido pelo dono;
 *  - projeção: ritmo = tokens usados ÷ tempo decorrido; esgota em (limite − usado) ÷ ritmo.
 */
public final class ClaudeCodeJanelas {
    private ClaudeCodeJanelas() {}

    public static final Duration SESSAO = Duration.ofHours(5);

    /** Uma mensagem do Claude Code: quando, quantos tokens e se foi Opus. */
    public record Evento(Instant quando, long tokens, boolean opus) {}

    public record Sessao(Instant inicio, Instant reset, long tokens, boolean ativa) {}

    public record Projecao(Instant esgotaEm, Instant reset, boolean antesDoReset) {}

    /** A sessão mais recente (ativa se ainda não passou 5 h da primeira mensagem dela). Null sem eventos. */
    public static Sessao sessao(List<Evento> eventos, Instant agora) {
        List<Evento> ord = eventos.stream().filter(e -> !e.quando().isAfter(agora))
                .sorted(Comparator.comparing(Evento::quando)).toList();
        if (ord.isEmpty()) return null;
        Instant inicio = null;
        long tokens = 0;
        for (Evento e : ord) {
            if (inicio == null || !e.quando().isBefore(inicio.plus(SESSAO))) {
                inicio = e.quando();
                tokens = 0;
            }
            tokens += e.tokens();
        }
        Instant reset = inicio.plus(SESSAO);
        return new Sessao(inicio, reset, tokens, agora.isBefore(reset));
    }

    /** O último reset semanal antes de {@code agora}: dia da semana e hora (0-23) no fuso informado. */
    public static Instant ultimoResetSemanal(Instant agora, DayOfWeek dia, int hora, ZoneId zona) {
        ZonedDateTime z = agora.atZone(zona).withHour(hora).withMinute(0).withSecond(0).withNano(0);
        int atras = (z.getDayOfWeek().getValue() - dia.getValue() + 7) % 7;
        z = z.minusDays(atras);
        if (z.toInstant().isAfter(agora)) z = z.minusDays(7);
        return z.toInstant();
    }

    public static long tokensDesde(List<Evento> eventos, Instant desde, Instant ate, boolean soOpus) {
        return eventos.stream()
                .filter(e -> !e.quando().isBefore(desde) && !e.quando().isAfter(ate) && (!soOpus || e.opus()))
                .mapToLong(Evento::tokens).sum();
    }

    /** Null quando não dá para projetar (sem limite, sem uso ou sem tempo decorrido). */
    public static Projecao projetar(long usados, long limite, Instant inicio, Instant reset, Instant agora) {
        if (limite <= 0 || usados <= 0 || !agora.isAfter(inicio)) return null;
        double ritmo = usados / (double) Duration.between(inicio, agora).toMillis(); // tokens por ms
        if (usados >= limite) return new Projecao(agora, reset, true);
        long faltam = Math.round((limite - usados) / ritmo);
        Instant esgota = agora.plusMillis(faltam);
        return new Projecao(esgota, reset, esgota.isBefore(reset));
    }
}
