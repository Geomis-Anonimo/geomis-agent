package com.geomis.docs;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Área reservada de Documentos com a documentação do próprio agente (REGRAS.md 15.3): {@code Sistema/Módulos/}.
 * O nome "Sistema" é reservado na raiz. Tudo dentro dele é travado para o dono (tela e API) e só o agente escreve,
 * e só com {@code salvar_doc} em README.md (índice ou de um módulo).
 */
public final class AreaAgente {
    private AreaAgente() {}

    public static final String RAIZ = "Sistema";
    public static final String AREA = RAIZ + "/Módulos";
    public static final String PROJETOS = AREA + "/projects";
    /** Pastas onde a documentação do agente já ficou (migradas para {@link #AREA} quando existirem). */
    public static final java.util.List<String> AREAS_ANTIGAS = java.util.List.of(
            "geomis/agente", "geomis-technologies/agente", "geomis-techonologies/agente");
    public static final String INDICE = AREA + "/README.md";
    private static final Pattern MODULO = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    /** Está na raiz reservada "Sistema" (a própria pasta ou qualquer coisa dentro dela, em qualquer caixa). */
    public static boolean reservado(String path) {
        if (path == null) return false;
        String p = path.replace('\\', '/').replaceAll("^/+", "");
        String primeiro = p.contains("/") ? p.substring(0, p.indexOf('/')) : p;
        return primeiro.trim().toLowerCase(Locale.ROOT).equals(RAIZ.toLowerCase(Locale.ROOT));
    }

    /** Nome de módulo aceito para pasta nova: minúsculas, números e hífen. */
    public static boolean moduloValido(String nome) {
        return nome != null && nome.length() <= 60 && MODULO.matcher(nome).matches();
    }

    /** Único arquivo que o agente grava na área: o índice ou {@code projects/<modulo>/README.md}. */
    public static boolean readmeGravavel(String path) {
        if (INDICE.equals(path)) return true;
        String prefixo = PROJETOS + "/";
        String sufixo = "/README.md";
        if (!path.startsWith(prefixo) || !path.endsWith(sufixo) || path.length() <= prefixo.length() + sufixo.length()) return false;
        return moduloValido(path.substring(prefixo.length(), path.length() - sufixo.length()));
    }

    public static boolean naArea(String path) {
        return path != null && (path.equals(AREA) || path.startsWith(AREA + "/"));
    }
}
