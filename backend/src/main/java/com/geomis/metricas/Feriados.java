package com.geomis.metricas;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Set;

/** Feriados nacionais do Brasil, mais Carnaval e Corpus Christi (dias em que o uso é de fim de semana). */
public final class Feriados {
    private Feriados() {}

    private static final Set<MonthDay> FIXOS = Set.of(MonthDay.of(1, 1), MonthDay.of(4, 21), MonthDay.of(5, 1), MonthDay.of(9, 7),
            MonthDay.of(10, 12), MonthDay.of(11, 2), MonthDay.of(11, 15), MonthDay.of(11, 20), MonthDay.of(12, 25));

    public static boolean eh(LocalDate dia) {
        if (FIXOS.contains(MonthDay.from(dia))) return true;
        LocalDate pascoa = pascoa(dia.getYear());
        // Carnaval (segunda e terça), Sexta-feira Santa e Corpus Christi
        return dia.equals(pascoa.minusDays(48)) || dia.equals(pascoa.minusDays(47))
                || dia.equals(pascoa.minusDays(2)) || dia.equals(pascoa.plusDays(60));
    }

    /** Domingo de Páscoa (algoritmo de Meeus/Butcher, calendário gregoriano). */
    static LocalDate pascoa(int ano) {
        int a = ano % 19, b = ano / 100, c = ano % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        return LocalDate.of(ano, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1);
    }
}
