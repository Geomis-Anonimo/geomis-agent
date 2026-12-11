package com.geomis.tarefas;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Regras puras do board (iguais às da API antiga). */
public final class TarefaRegras {
    private TarefaRegras() {}

    public static final List<String> STATUS = List.of("A_FAZER", "FAZENDO", "BLOQUEADO", "FEITO");
    public static final List<String> PRIORIDADES = List.of("BAIXA", "MEDIA", "ALTA", "URGENTE");
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9_-]{1,60}$");
    private static final Pattern TAG = Pattern.compile("^[^\\s]{1,30}$");
    private static final Pattern MD_PATH = Pattern.compile("^(?!/)(?!.*\\.\\.)[^\\\\:*?\"<>|]{1,500}\\.md$");

    public static String status(String s) {
        String v = s == null ? "A_FAZER" : s.trim().toUpperCase(Locale.ROOT);
        if (!STATUS.contains(v)) throw new IllegalArgumentException("Status inválido: " + s);
        return v;
    }

    public static String prioridade(String p) {
        String v = p == null ? "MEDIA" : p.trim().toUpperCase(Locale.ROOT);
        if (!PRIORIDADES.contains(v)) throw new IllegalArgumentException("Prioridade inválida: " + p);
        return v;
    }

    public static String slug(String s) {
        if (s == null || !SLUG.matcher(s).matches()) {
            throw new IllegalArgumentException("Slug inválido: use minúsculas, números, - e _.");
        }
        return s;
    }

    /** Tags: minúsculas, sem repetidas, até 30 caracteres e sem espaços. No máximo 15. */
    public static List<String> tags(List<String> tags) {
        if (tags == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String t : tags) {
            if (t == null) continue;
            String v = t.trim().toLowerCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            if (!TAG.matcher(v).matches()) throw new IllegalArgumentException("Tag inválida: \"" + t + "\" (sem espaços, até 30 caracteres).");
            out.add(v);
        }
        if (out.size() > 15) throw new IllegalArgumentException("No máximo 15 tags.");
        return new ArrayList<>(out);
    }

    /** Link: URL http(s):// ou caminho .md relativo à raiz dos Documentos. */
    public static String link(String link) {
        if (link == null || link.isBlank()) return null;
        String v = link.trim();
        if (v.length() > 500) throw new IllegalArgumentException("Link longo demais.");
        if (v.startsWith("http://") || v.startsWith("https://")) {
            if (v.chars().anyMatch(Character::isWhitespace)) throw new IllegalArgumentException("Link inválido.");
            return v;
        }
        if (MD_PATH.matcher(v).matches()) return v;
        throw new IllegalArgumentException("Link deve ser http(s):// ou um caminho .md dos Documentos.");
    }

    /** BLOQUEADO exige motivo; fora de BLOQUEADO o motivo é apagado. */
    public static String motivo(String status, String motivo) {
        if ("BLOQUEADO".equals(status)) {
            if (motivo == null || motivo.isBlank()) throw new IllegalArgumentException("BLOQUEADO exige motivoBloqueio.");
            String m = motivo.trim();
            return m.length() > 500 ? m.substring(0, 500) : m;
        }
        return null;
    }

    /** Para busca sem acento. */
    public static String fold(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }
}
