package com.geomis.lembretes;

import com.geomis.common.Text;

import java.time.*;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entende o campo "Quando" do modelo de lembrete, em português. Sem Spring.
 *   18/12/2026 15:00 · 18/12 15h · hoje 17h30 · amanhã às 9h       -> UNICA
 *   todo dia 9h30 · diariamente 08:00                                -> DIARIA
 *   toda quinta 9h · toda segunda-feira às 08:30                     -> SEMANAL
 *   todo mês dia 5 8h · todo dia 5 do mês às 8h                     -> MENSAL
 */
public final class QuandoParser {
    private QuandoParser() {}

    private static final Pattern HORA = Pattern.compile("(?:as\\s+)?(\\d{1,2})(?:\\s*[:h]\\s*(\\d{2})?|\\s*horas?)(?!\\d)");
    private static final Pattern DATA = Pattern.compile("(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?");
    private static final Pattern MENSAL = Pattern.compile("(?:todo\\s+mes\\s+(?:no\\s+)?dia\\s+(\\d{1,2})|todo\\s+dia\\s+(\\d{1,2})\\s+(?:de\\s+cada\\s+mes|do\\s+mes))");
    private static final Map<String, DayOfWeek> DIAS = Map.of(
            "segunda", DayOfWeek.MONDAY, "terca", DayOfWeek.TUESDAY, "quarta", DayOfWeek.WEDNESDAY,
            "quinta", DayOfWeek.THURSDAY, "sexta", DayOfWeek.FRIDAY, "sabado", DayOfWeek.SATURDAY, "domingo", DayOfWeek.SUNDAY);

    public static final String EXEMPLOS = "18/12/2026 15:00 · amanhã 9h · todo dia 9h30 · toda quinta 9h · todo mês dia 5 8h";

    /** @param hoje data local de São Paulo (para "hoje", "amanhã" e datas sem ano). */
    public static Recorrencia parse(String raw, LocalDate hoje) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Preencha \"Quando\". Ex.: " + EXEMPLOS);
        String s = Text.fold(raw).replaceAll("\\s+", " ").trim();
        LocalTime hora = hora(s);

        Matcher m = MENSAL.matcher(s);
        if (m.find()) {
            int dia = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
            if (dia < 1 || dia > 31) throw new IllegalArgumentException("Dia do mês deve ser de 1 a 31.");
            return new Recorrencia("MENSAL", null, exigir(hora, raw), null, dia);
        }
        if (s.startsWith("todo dia") || s.startsWith("todos os dias") || s.startsWith("diariamente")) {
            return new Recorrencia("DIARIA", null, exigir(hora, raw), null, null);
        }
        if (s.startsWith("toda ") || s.startsWith("todo ") || s.startsWith("todas as ") || s.startsWith("todos os ")) {
            for (Map.Entry<String, DayOfWeek> d : DIAS.entrySet()) {
                if (s.contains(d.getKey())) return new Recorrencia("SEMANAL", null, exigir(hora, raw), d.getValue(), null);
            }
            throw new IllegalArgumentException("Não entendi a repetição em \"" + raw + "\". Ex.: " + EXEMPLOS);
        }
        LocalDate data;
        Matcher dm = DATA.matcher(s);
        if (s.startsWith("hoje")) data = hoje;
        else if (s.startsWith("amanha")) data = hoje.plusDays(1);
        else if (dm.find()) {
            int d = Integer.parseInt(dm.group(1));
            int mes = Integer.parseInt(dm.group(2));
            Integer ano = dm.group(3) == null ? null : Integer.parseInt(dm.group(3));
            if (ano != null && ano < 100) ano += 2000;
            try {
                data = LocalDate.of(ano == null ? hoje.getYear() : ano, mes, d);
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("Data inválida: " + dm.group());
            }
            if (ano == null && data.isBefore(hoje)) data = data.plusYears(1); // "18/01" em dezembro = ano que vem
            // a hora não pode ser confundida com a data: procura depois dela
            hora = hora(s.substring(dm.end()));
        } else {
            throw new IllegalArgumentException("Não entendi \"" + raw + "\". Ex.: " + EXEMPLOS);
        }
        return new Recorrencia("UNICA", data.atTime(exigir(hora, raw)), null, null, null);
    }

    static LocalTime hora(String s) {
        Matcher m = HORA.matcher(s.replaceAll("\\d{1,2}/\\d{1,2}(/\\d{2,4})?", " "));
        LocalTime found = null;
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (h <= 23 && min <= 59) found = LocalTime.of(h, min); // fica com a última hora citada
        }
        return found;
    }

    private static LocalTime exigir(LocalTime h, String raw) {
        if (h == null) throw new IllegalArgumentException("Faltou a hora em \"" + raw + "\". Ex.: 9h, 09:30, 15h45.");
        return h;
    }
}
