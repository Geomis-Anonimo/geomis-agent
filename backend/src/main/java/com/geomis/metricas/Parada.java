package com.geomis.metricas;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.util.Map;

/**
 * Alarme de parada, a queda a zero (REGRAS.md 22.7). Vale só para as séries de {@link #MINIMO_ESPERADO}; nas demais, e em
 * qualquer queda que não chegue a zero, continua sem alarme. Vem desligada (mínimo 0): no uso pessoal o zero é normal.
 * Sem acesso a banco: só contas.
 */
public final class Parada {
    private Parada() {}

    /** série → parâmetro com o volume esperado (por minuto) acima do qual o zero é problema; 0 desliga a série. */
    static final Map<String, String> MINIMO_ESPERADO = Map.of(
            "app.req_min", "parada_min_requisicoes",
            "db.queries_min", "parada_min_consultas",
            "whatsapp.recebidas_min", "parada_min_whatsapp");

    /** Com base fraca só vale o horário comercial: segunda a sexta, fora de feriado, de {@code inicio} até antes de {@code fim}. */
    public static boolean horarioComercial(Instant quando, ZoneId zona, int inicio, int fim) {
        ZonedDateTime z = quando.atZone(zona);
        DayOfWeek dia = Baseline.tipoDeDia(z.toLocalDate()); // feriado vira domingo
        return dia != DayOfWeek.SATURDAY && dia != DayOfWeek.SUNDAY && z.getHour() >= inicio && z.getHour() < fim;
    }
}
