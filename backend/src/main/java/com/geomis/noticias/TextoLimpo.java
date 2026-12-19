package com.geomis.noticias;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Limpeza de texto de feed: sem HTML, sem entidades, sem espaços repetidos. O resultado é sempre texto puro. */
public final class TextoLimpo {
    private TextoLimpo() {}

    public static final int RESUMO_MAX = 300;
    public static final int TITULO_MAX = 300;

    private static final Pattern BLOCOS_MORTOS = Pattern.compile("(?is)<(script|style|iframe|object|embed)\\b.*?(</\\1\\s*>|$)");
    private static final Pattern COMENTARIOS = Pattern.compile("(?s)<!--.*?(-->|$)");
    private static final Pattern CDATA = Pattern.compile("(?s)<!\\[CDATA\\[(.*?)(\\]\\]>|$)");
    private static final Pattern TAG = Pattern.compile("(?s)</?[a-zA-Z!?][^>]*>?");
    private static final Pattern ENTIDADE = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});");
    private static final Pattern ESPACOS = Pattern.compile("[\\s\\u00a0\\u200b]+");
    private static final Pattern CONTROLE = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");

    /** Remove HTML (tags, scripts, comentários), decodifica entidades e compacta espaços. Não corta o tamanho. */
    public static String limpar(String bruto) {
        if (bruto == null) return "";
        String s = CDATA.matcher(bruto).replaceAll("$1");
        s = COMENTARIOS.matcher(s).replaceAll(" ");
        s = BLOCOS_MORTOS.matcher(s).replaceAll(" ");
        s = TAG.matcher(s).replaceAll(" ");
        s = decodificar(s);
        // O feed pode trazer HTML escapado duas vezes: passa de novo para não sobrar tag
        if (s.indexOf('<') >= 0) {
            s = BLOCOS_MORTOS.matcher(s).replaceAll(" ");
            s = TAG.matcher(s).replaceAll(" ");
        }
        s = CONTROLE.matcher(s).replaceAll(" ");
        return ESPACOS.matcher(s).replaceAll(" ").trim();
    }

    /** Resumo curto: texto limpo cortado em {@link #RESUMO_MAX} caracteres, sem partir palavra, com reticências. */
    public static String resumo(String bruto) {
        return cortar(limpar(bruto), RESUMO_MAX);
    }

    public static String titulo(String bruto) {
        return cortar(limpar(bruto), TITULO_MAX);
    }

    static String cortar(String s, int max) {
        if (s.length() <= max) return s;
        int corte = s.lastIndexOf(' ', max - 1);
        if (corte < max / 2) corte = max - 1;
        return s.substring(0, corte).stripTrailing() + "…";
    }

    private static String decodificar(String s) {
        Matcher m = ENTIDADE.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(entidade(m.group(1), m.group())));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String entidade(String nome, String original) {
        try {
            if (nome.startsWith("#x") || nome.startsWith("#X")) return new String(Character.toChars(Integer.parseInt(nome.substring(2), 16)));
            if (nome.startsWith("#")) return new String(Character.toChars(Integer.parseInt(nome.substring(1))));
        } catch (IllegalArgumentException e) {
            return " ";
        }
        return switch (nome) {
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "quot" -> "\"";
            case "apos" -> "'";
            case "nbsp" -> " ";
            case "hellip" -> "…";
            case "mdash" -> "—";
            case "ndash" -> "–";
            case "lsquo", "rsquo" -> "'";
            case "ldquo", "rdquo" -> "\"";
            case "copy" -> "©";
            default -> original;
        };
    }

    /** Minúsculo e sem acento: base da comparação de palavras-chave. */
    public static String semAcento(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }
}
