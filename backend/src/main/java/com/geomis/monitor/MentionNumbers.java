package com.geomis.monitor;

import com.geomis.common.BusinessException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Números que contam como "me mencionaram" nos monitoramentos (Configurações → Menções no WhatsApp).
 * Só dígitos, com DDI e DDD. Celular do Brasil vale com e sem o 9 extra, porque contas antigas do
 * WhatsApp ainda usam o JID sem ele (55 11 8xxx-xxxx).
 */
public final class MentionNumbers {

    public static final int MAX = 10;

    private MentionNumbers() {}

    /** Limpa e valida o que veio da tela. Lança erro com mensagem para o dono se algo estiver errado. */
    public static List<String> normalize(List<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String r : raw) {
                if (r == null || r.isBlank()) continue;
                String d = r.replaceAll("\\D", "");
                if (d.length() < 10 || d.length() > 15) {
                    throw new BusinessException("Número inválido: \"" + r.strip() + "\". Use DDI + DDD + número, ex.: 5511999999999.");
                }
                out.add(d);
            }
        }
        if (out.size() > MAX) throw new BusinessException("No máximo " + MAX + " números.");
        return new ArrayList<>(out);
    }

    /** Formas em que o número pode aparecer no WhatsApp (com e sem o 9 no Brasil). */
    public static Set<String> variants(String digits) {
        Set<String> v = new LinkedHashSet<>();
        v.add(digits);
        if (digits.startsWith("55")) {
            if (digits.length() == 13 && digits.charAt(4) == '9') v.add(digits.substring(0, 4) + digits.substring(5));
            else if (digits.length() == 12) v.add(digits.substring(0, 4) + "9" + digits.substring(4));
        }
        return v;
    }

    /** A mensagem menciona algum dos números? Pela marcação (@ no WhatsApp) ou pelo texto "@5511...". */
    public static boolean mentioned(List<String> numbers, List<String> mentionedJids, String text) {
        for (String n : numbers) {
            for (String v : variants(n)) {
                if (mentionedJids != null && mentionedJids.stream().anyMatch(j -> j.startsWith(v + "@"))) return true;
                if (text != null && text.contains("@" + v)) return true;
            }
        }
        return false;
    }
}
