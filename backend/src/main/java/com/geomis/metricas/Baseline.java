package com.geomis.metricas;

import com.geomis.metricas.FaixaNormal.Faixa;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Escolhe o histórico comparável e calcula a faixa normal (REGRAS.md 22.7). Sem acesso a banco: só contas.
 * Comparável = mesmo dia da semana e hora no fuso do painel; feriado conta como domingo.
 */
public final class Baseline {
    private Baseline() {}

    /** Uma hora agregada: quantas leituras, soma e soma dos quadrados. */
    public record Hora(Instant inicio, long n, double soma, double somaQuad) {}

    static DayOfWeek tipoDeDia(LocalDate dia) {
        return Feriados.eh(dia) ? DayOfWeek.SUNDAY : dia.getDayOfWeek();
    }

    /** O histórico comparável: a faixa (null se não há nenhuma leitura) e de quantas datas diferentes ela saiu. */
    public record Comparaveis(Faixa faixa, int datas) {}

    /** A hora em andamento nunca entra: a anomalia não vira a própria referência. */
    public static Comparaveis comparaveis(List<Hora> horas, Instant quando, int semanas, ZoneId zona) {
        ZonedDateTime alvo = quando.atZone(zona);
        DayOfWeek tipo = tipoDeDia(alvo.toLocalDate());
        Instant desde = quando.minus(Duration.ofDays(semanas * 7L)).truncatedTo(ChronoUnit.HOURS);
        Instant ate = quando.truncatedTo(ChronoUnit.HOURS);
        long n = 0;
        double soma = 0, somaQuad = 0;
        Set<LocalDate> datas = new HashSet<>();
        for (Hora h : horas) {
            if (h.inicio().isBefore(desde) || !h.inicio().isBefore(ate)) continue;
            ZonedDateTime z = h.inicio().atZone(zona);
            if (z.getHour() != alvo.getHour() || tipoDeDia(z.toLocalDate()) != tipo) continue;
            n += h.n();
            soma += h.soma();
            somaQuad += h.somaQuad();
            datas.add(z.toLocalDate());
        }
        return new Comparaveis(n == 0 ? null : FaixaNormal.de(n, soma, somaQuad), datas.size());
    }

    /**
     * @param minimoDias quantas datas diferentes são necessárias (várias leituras da mesma hora contam como uma só)
     * @return null se não há datas suficientes
     */
    public static Faixa faixa(List<Hora> horas, Instant quando, int semanas, int minimoDias, ZoneId zona) {
        Comparaveis c = comparaveis(horas, quando, semanas, zona);
        return c.datas() < minimoDias ? null : c.faixa();
    }
}
