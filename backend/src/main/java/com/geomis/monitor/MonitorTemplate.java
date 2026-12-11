package com.geomis.monitor;

import com.geomis.common.Text;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Modelo de monitoramento enviado pelo WhatsApp: texto e parser. Sem dependência de Spring. */
public final class MonitorTemplate {
    private MonitorTemplate() {}

    public static final String HEADER = "--Monitoramento pelo Agente--";

    public static final String BLANK = """
            --Monitoramento pelo Agente--
            É grupo?: sim
            Nome do grupo ou número do contato:\s
            Palavras-chave (separe por vírgula):\s
            Avisar quando me mencionarem?: sim""";

    /** Resultado do parse: ou a regra, ou a lista de erros. */
    public record Result(MonitorRuleInput input, List<String> errors) {
        public boolean ok() { return errors.isEmpty(); }
    }

    public static boolean looksLikeTemplate(String text) {
        return text != null && Text.key(firstLine(text)).equals(Text.key(HEADER));
    }

    public static Result parse(String text) {
        List<String> errors = new ArrayList<>();
        if (!looksLikeTemplate(text)) {
            errors.add("A primeira linha precisa ser: " + HEADER);
            return new Result(null, errors);
        }

        String isGroupRaw = null, target = null, keywordsRaw = null, mentionRaw = null;

        for (String line : text.split("\\R")) {
            int idx = line.indexOf(':');
            if (idx < 0) continue;
            String label = Text.key(line.substring(0, idx));
            String value = line.substring(idx + 1).trim();

            if (label.equals("egrupo")) isGroupRaw = value;
            else if (label.startsWith("nomedogrupo")) target = value;
            else if (label.startsWith("palavraschave")) keywordsRaw = value;
            else if (label.startsWith("avisarquandomemencionarem")) mentionRaw = value;
        }

        Boolean isGroup = yesNo(isGroupRaw);
        if (isGroupRaw == null) errors.add("Campo \"É grupo?\" não encontrado.");
        else if (isGroup == null) errors.add("\"É grupo?\" deve ser sim ou não.");

        if (target == null) errors.add("Campo \"Nome do grupo ou número do contato\" não encontrado.");
        else if (target.isBlank()) errors.add("Preencha \"Nome do grupo ou número do contato\".");
        else if (Boolean.FALSE.equals(isGroup) && !isPhone(target))
            errors.add("Para contato, informe o número com DDI e DDD, só dígitos. Ex.: 5511999999999");

        Boolean mention = mentionRaw == null ? Boolean.TRUE : yesNo(mentionRaw);
        if (mention == null) errors.add("\"Avisar quando me mencionarem?\" deve ser sim ou não.");

        List<String> keywords = splitKeywords(keywordsRaw);
        if (keywords.isEmpty() && !Boolean.TRUE.equals(mention))
            errors.add("Informe ao menos uma palavra-chave ou marque \"Avisar quando me mencionarem?: sim\".");

        if (!errors.isEmpty()) return new Result(null, errors);
        return new Result(new MonitorRuleInput(isGroup, target.trim(), keywords, mention), List.of());
    }

    public static List<String> splitKeywords(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String k : raw.split("[,;]")) {
            String t = k.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return List.copyOf(out);
    }

    public static boolean isPhone(String s) {
        return s != null && s.replaceAll("[\\s+()-]", "").matches("\\d{10,15}");
    }

    public static String digits(String s) {
        return s.replaceAll("\\D", "");
    }

    static Boolean yesNo(String raw) {
        if (raw == null) return null;
        String k = Text.key(raw);
        if (k.equals("sim") || k.equals("s")) return true;
        if (k.equals("nao") || k.equals("n")) return false;
        return null;
    }

    private static String firstLine(String text) {
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) return line;
        }
        return "";
    }
}
