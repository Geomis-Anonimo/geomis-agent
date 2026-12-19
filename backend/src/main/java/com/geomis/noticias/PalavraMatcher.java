package com.geomis.noticias;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Palavra-chave contra título e resumo (REGRAS.md 23.5): sem diferenciar maiúsculas nem acentos e por palavra inteira
 * ("java" não casa com "javascript"; "CVE" casa com "CVE-2026-1234"). A palavra pode ter vários termos ("zero day").
 */
public final class PalavraMatcher {
    private PalavraMatcher() {}

    public record Palavra(long id, String texto, Long categoriaId) {}

    static Pattern padrao(String palavra) {
        String p = TextoLimpo.semAcento(palavra).trim().replaceAll("\\s+", " ");
        if (p.isEmpty()) return null;
        String corpo = Pattern.quote(p).replace(" ", "\\E\\s+\\Q");
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + corpo + "(?![\\p{L}\\p{N}])");
    }

    public static boolean contem(String titulo, String resumo, String palavra) {
        Pattern p = padrao(palavra);
        if (p == null) return false;
        String texto = TextoLimpo.semAcento(titulo + " " + (resumo == null ? "" : resumo));
        return p.matcher(texto).find();
    }

    /** As palavras que casam com a notícia (que está na categoria dada); palavra com categoria só vale para ela. */
    public static List<Palavra> casadas(String titulo, String resumo, long categoriaId, List<Palavra> palavras) {
        List<Palavra> out = new ArrayList<>();
        for (Palavra p : palavras) {
            if (p.categoriaId() != null && p.categoriaId() != categoriaId) continue;
            if (contem(titulo, resumo, p.texto())) out.add(p);
        }
        return out;
    }
}
