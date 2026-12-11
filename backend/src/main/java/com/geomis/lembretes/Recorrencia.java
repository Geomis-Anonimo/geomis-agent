package com.geomis.lembretes;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

/**
 * Regras de recorrência (iguais às da API antiga). Sem Spring: testável isolado.
 * Horários são locais de São Paulo.
 */
public record Recorrencia(String tipo, LocalDateTime dataHora, LocalTime hora, DayOfWeek diaSemana, Integer diaMes) {
    public static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

    /** Valida os campos exigidos por tipo. Lança IllegalArgumentException com a mensagem para o usuário. */
    public Recorrencia validar() {
        if (tipo == null) throw new IllegalArgumentException("Informe o tipo de recorrência.");
        switch (tipo) {
            case "UNICA" -> { if (dataHora == null) throw new IllegalArgumentException("UNICA exige dataHora."); }
            case "DIARIA" -> { if (hora == null) throw new IllegalArgumentException("DIARIA exige hora."); }
            case "SEMANAL" -> {
                if (hora == null || diaSemana == null) throw new IllegalArgumentException("SEMANAL exige diaSemana e hora.");
            }
            case "MENSAL" -> {
                if (hora == null || diaMes == null) throw new IllegalArgumentException("MENSAL exige diaMes e hora.");
                if (diaMes < 1 || diaMes > 31) throw new IllegalArgumentException("diaMes deve ser de 1 a 31.");
            }
            default -> throw new IllegalArgumentException("Tipo de recorrência inválido: " + tipo);
        }
        return this;
    }

    /**
     * Próxima ocorrência estritamente depois de {@code depois}. Vazio = não há (única já passou).
     * MENSAL em dia que o mês não tem (31 em abril) cai no último dia do mês.
     */
    public java.util.Optional<ZonedDateTime> proxima(ZonedDateTime depois) {
        ZonedDateTime ref = depois.withZoneSameInstant(FUSO);
        return switch (tipo) {
            case "UNICA" -> {
                ZonedDateTime t = dataHora.atZone(FUSO);
                yield t.isAfter(ref) ? java.util.Optional.of(t) : java.util.Optional.empty();
            }
            case "DIARIA" -> {
                ZonedDateTime t = ref.toLocalDate().atTime(hora).atZone(FUSO);
                yield java.util.Optional.of(t.isAfter(ref) ? t : ref.toLocalDate().plusDays(1).atTime(hora).atZone(FUSO));
            }
            case "SEMANAL" -> {
                LocalDate d = ref.toLocalDate().with(TemporalAdjusters.nextOrSame(diaSemana));
                ZonedDateTime t = d.atTime(hora).atZone(FUSO);
                if (!t.isAfter(ref)) t = d.plusWeeks(1).atTime(hora).atZone(FUSO);
                yield java.util.Optional.of(t);
            }
            case "MENSAL" -> {
                YearMonth ym = YearMonth.from(ref);
                ZonedDateTime t = noMes(ym);
                if (!t.isAfter(ref)) t = noMes(ym.plusMonths(1));
                yield java.util.Optional.of(t);
            }
            default -> java.util.Optional.empty();
        };
    }

    private ZonedDateTime noMes(YearMonth ym) {
        int dia = Math.min(diaMes, ym.lengthOfMonth());
        return ym.atDay(dia).atTime(hora).atZone(FUSO);
    }

    public String descrever() {
        return switch (tipo) {
            case "UNICA" -> "uma vez em " + dataHora.toLocalDate() + " " + dataHora.toLocalTime();
            case "DIARIA" -> "todo dia às " + hora;
            case "SEMANAL" -> "toda " + diaPt(diaSemana) + " às " + hora;
            case "MENSAL" -> "todo dia " + diaMes + " às " + hora;
            default -> tipo;
        };
    }

    static String diaPt(DayOfWeek d) {
        return switch (d) {
            case MONDAY -> "segunda"; case TUESDAY -> "terça"; case WEDNESDAY -> "quarta"; case THURSDAY -> "quinta";
            case FRIDAY -> "sexta"; case SATURDAY -> "sábado"; case SUNDAY -> "domingo";
        };
    }
}
