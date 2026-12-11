package com.geomis.tools;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Regras puras de ferramentas: nomes, permissão padrão e resumo para o registro. */
public final class ToolPolicy {
    private ToolPolicy() {}

    public static final String ALLOW = "allow";
    public static final String ASK = "ask";
    public static final String DENY = "deny";
    public static final String INTERNAL_PREFIX = "geomis";

    private static final Pattern RISKY = Pattern.compile(
            "(delete|remove|destroy|drop|purge|wipe|publish|deploy|send|post|transfer|pay|merge|revoke|archive|apagar|remover|excluir|publicar|enviar)",
            Pattern.CASE_INSENSITIVE);

    /**
     * Permissão inicial de uma ferramenta de MCP.
     * - readOnlyHint = true -> liberada
     * - nome com cara de ação destrutiva/externa -> perguntar antes
     * - destructiveHint = false -> liberada
     * - sem informação -> perguntar antes (o padrão do MCP é considerar destrutiva)
     */
    public static String defaultPermission(String name, Boolean readOnlyHint, Boolean destructiveHint) {
        if (Boolean.TRUE.equals(readOnlyHint)) return ALLOW;
        if (name != null && RISKY.matcher(name).find()) return ASK;
        if (Boolean.FALSE.equals(destructiveHint)) return ALLOW;
        return ASK;
    }

    public static boolean looksDestructive(String name, Boolean readOnlyHint, Boolean destructiveHint) {
        if (Boolean.TRUE.equals(readOnlyHint)) return false;
        return (name != null && RISKY.matcher(name).find()) || !Boolean.FALSE.equals(destructiveHint);
    }

    /** Slug do servidor: minúsculo, sem acento, [a-z0-9_], até 20 caracteres. */
    public static String slug(String name) {
        String s = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.isEmpty()) s = "mcp";
        if (s.length() > 20) s = s.substring(0, 20);
        if (s.equals(INTERNAL_PREFIX)) s = "mcp_" + s; // "geomis" é reservado para as skills internas
        return s;
    }

    /**
     * Nome exposto ao modelo: <slug>__<ferramenta>, só [a-zA-Z0-9_-], até 50 caracteres
     * (no Claude vira mcp__geomis__<nome>, e Claude e OpenAI aceitam no máximo 64).
     */
    public static final int MAX_KEY = 50;

    public static String toolKey(String slug, String toolName) {
        String t = toolName.replaceAll("[^a-zA-Z0-9_-]", "_");
        String key = slug + "__" + t;
        return key.length() > MAX_KEY ? key.substring(0, MAX_KEY) : key;
    }

    public static boolean validPermission(String p) {
        return ALLOW.equals(p) || ASK.equals(p) || DENY.equals(p);
    }

    /** Resumo curto para o registro: sem quebras de linha e com limite de tamanho. */
    public static String summarize(String text, int max) {
        if (text == null) return "";
        String s = text.replaceAll("\\s+", " ").trim();
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
