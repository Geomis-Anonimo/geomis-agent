package com.geomis.lembretes;

import com.geomis.command.TemplateFields;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Modelo de lembrete enviado pelo WhatsApp. Sem Spring: só lê e valida o texto. */
public final class LembreteTemplate {
    private LembreteTemplate() {}

    public static final String HEADER = "--Lembrete pelo Agente--";

    public static String blank(String titulo) {
        return HEADER + "\n"
                + "Título: " + (titulo == null ? "" : titulo) + "\n"
                + "Quando: \n"
                + "Avisar quantos minutos antes: 5\n"
                + "Participantes (opcional): \n"
                + "Documento (opcional): \n"
                + "Mensagem (opcional, pode ter várias linhas): ";
    }

    public record Result(LembreteService.Input input, List<String> errors) {
        public boolean ok() { return errors.isEmpty(); }
    }

    private static final List<String> LABELS = List.of("titulo", "quando", "avisarquantosminutosantes", "participantes",
            "documento", "mensagem");
    private static final Pattern PARTICIPANTE = Pattern.compile("^\\s*([^()]+?)\\s*(?:\\(([^)]*)\\))?\\s*$");

    public static boolean matches(String text) {
        return TemplateFields.hasHeader(text, HEADER);
    }

    public static Result parse(String text, LocalDate hoje) {
        List<String> errors = new ArrayList<>();
        Map<String, String> f = TemplateFields.parse(text, LABELS);

        String titulo = f.getOrDefault("titulo", "").trim();
        if (titulo.isEmpty()) errors.add("Preencha \"Título\".");

        Recorrencia rec = null;
        try {
            rec = QuandoParser.parse(f.get("quando"), hoje);
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage());
        }

        Integer antecedencia = 5;
        String rawAnt = f.get("avisarquantosminutosantes");
        if (rawAnt != null && !rawAnt.isBlank()) {
            String digits = rawAnt.replaceAll("\\D", "");
            if (digits.isEmpty() || digits.length() > 5 || Integer.parseInt(digits) > 10080) {
                errors.add("\"Avisar quantos minutos antes\" deve ser um número de 0 a 10080.");
            } else {
                antecedencia = Integer.parseInt(digits);
            }
        }

        List<Aviso.Participante> participantes = new ArrayList<>();
        String rawPart = f.get("participantes");
        if (rawPart != null && !rawPart.isBlank()) {
            for (String p : rawPart.split("[,;\\n]")) {
                Matcher m = PARTICIPANTE.matcher(p);
                if (p.isBlank() || !m.matches()) continue;
                participantes.add(new Aviso.Participante(m.group(1).trim(), m.group(2) == null ? null : m.group(2).trim()));
            }
        }

        if (!errors.isEmpty()) return new Result(null, errors);
        String doc = f.get("documento");
        String msg = f.get("mensagem");
        return new Result(new LembreteService.Input(titulo, null, msg == null || msg.isBlank() ? null : msg, rec,
                antecedencia, doc == null || doc.isBlank() ? null : doc.trim(), participantes), List.of());
    }
}
