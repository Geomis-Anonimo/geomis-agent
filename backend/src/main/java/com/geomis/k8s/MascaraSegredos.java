package com.geomis.k8s;

import java.util.regex.Pattern;

/**
 * Máscara de segredos nos logs de pod (REGRAS.md 24). Cobre os padrões comuns: Authorization, Bearer, token, password,
 * secret, api key e chaves privadas PEM. Não é garantia (um segredo sem padrão passa): por isso a tela avisa "máscara ligada".
 * A Ponte aplica a dela e o backend aplica de novo (defesa em profundidade).
 */
public final class MascaraSegredos {
    public static final String MASCARA = "***";

    private static final Pattern PEM = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|$)", Pattern.DOTALL);
    private static final Pattern AUTH = Pattern.compile("(?i)(authorization\\s*[:=]\\s*)(bearer\\s+|basic\\s+|token\\s+)?[^\\s\"',;]+");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern CHAVE_VALOR = Pattern.compile(
            "(?i)((?:[\\w.-]*?(?:token|passw(?:or)?d|passwd|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|connection[_-]?string|conn[_-]?str)[\\w.-]*)\"?\\s*[:=]\\s*\"?)([^\\s\"',;&}]+)");
    private static final Pattern URL_SENHA = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://[^\\s:/@]+:)([^\\s@/]+)(@)");
    private static final Pattern CONHECIDOS = Pattern.compile(
            "\\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9-]{10,}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,})\\b");

    private static final Pattern NOME_SENSIVEL = Pattern.compile("(?i).*(token|passw|pwd|secret|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|authorization|connection[_-]?string|conn[_-]?str).*");

    private MascaraSegredos() {}

    /**
     * YAML/detalhe de um recurso: valores de variáveis de ambiente e campos com nome sensível viram "***", e a anotação
     * last-applied-configuration (guarda uma cópia do manifesto, com os valores) some. Devolve cópia; não altera a entrada.
     */
    @SuppressWarnings("unchecked")
    public static Object mascararObjeto(Object o) {
        if (o instanceof java.util.Map<?, ?> m) {
            java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
            Object nomeVar = m.get("name");
            boolean varSensivel = nomeVar instanceof String n && NOME_SENSIVEL.matcher(n).matches();
            for (java.util.Map.Entry<?, ?> e : m.entrySet()) {
                String k = String.valueOf(e.getKey());
                Object v = e.getValue();
                if (k.equals("kubectl.kubernetes.io/last-applied-configuration")) continue;
                if (v instanceof String && (NOME_SENSIVEL.matcher(k).matches() || (varSensivel && k.equals("value")))) out.put(k, MASCARA);
                // variável de ambiente com valor direto que parece segredo (URL com senha, token conhecido, chave privada...)
                else if (v instanceof String sv && k.equals("value") && nomeVar instanceof String && !mascarar(sv).equals(sv)) out.put(k, MASCARA);
                else out.put(k, mascararObjeto(v));
            }
            return out;
        }
        if (o instanceof java.util.List<?> l) {
            java.util.List<Object> out = new java.util.ArrayList<>();
            for (Object v : l) out.add(mascararObjeto(v));
            return out;
        }
        return o;
    }

    /** Texto que a tela mostra no lugar do valor de uma chave de Secret (o tamanho vem depois, entre parênteses). */
    public static final String OCULTO = "••••";
    private static final Pattern JA_OCULTO = Pattern.compile("^••••( \\(\\d{1,9} B\\))?$");

    /**
     * ConfigMap: mostra os valores, mas aplica a máscara de segredos nas chaves (nome sensível) e nos valores (padrões de senha,
     * token, Bearer, connection string, chave privada). Valores binários não são exibidos.
     */
    @SuppressWarnings("unchecked")
    public static Object mascararConfigMap(Object o) {
        Object m = mascararObjeto(o);
        if (!(m instanceof java.util.Map<?, ?> raiz)) return m;
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>((java.util.Map<String, Object>) raiz);
        if (out.get("data") instanceof java.util.Map<?, ?> d) {
            java.util.Map<String, Object> nd = new java.util.LinkedHashMap<>();
            d.forEach((k, v) -> nd.put(String.valueOf(k), v instanceof String sv ? mascarar(sv) : v));
            out.put("data", nd);
        }
        if (out.get("binaryData") instanceof java.util.Map<?, ?> b) {
            java.util.Map<String, Object> nb = new java.util.LinkedHashMap<>();
            b.forEach((k, v) -> nb.put(String.valueOf(k), "(binário oculto)"));
            out.put("binaryData", nb);
        }
        return out;
    }

    /**
     * Secret: {@code data} e {@code stringData} nunca saem com valor. Cada chave vira "••••" (a Ponte já manda "•••• (N B)":
     * o tamanho em bytes é mantido; qualquer outra coisa vira só "••••"). Defesa em profundidade: o backend repete o que a Ponte fez.
     */
    @SuppressWarnings("unchecked")
    public static Object sanitizarSecret(Object o) {
        if (!(o instanceof java.util.Map<?, ?> raiz)) return o;
        java.util.Map<String, Object> copia = new java.util.LinkedHashMap<>((java.util.Map<String, Object>) raiz);
        java.util.Map<String, Object> campos = new java.util.LinkedHashMap<>();
        for (String campo : new String[]{"data", "stringData"}) {
            Object d = copia.remove(campo);
            if (d instanceof java.util.Map<?, ?> dm) {
                java.util.Map<String, Object> nd = new java.util.LinkedHashMap<>();
                dm.forEach((k, v) -> nd.put(String.valueOf(k), v instanceof String sv && JA_OCULTO.matcher(sv).matches() ? sv : OCULTO));
                campos.put(campo, nd);
            }
        }
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>((java.util.Map<String, Object>) mascararObjeto(copia));
        out.putAll(campos);
        return out;
    }

    public static String mascarar(String texto) {
        if (texto == null || texto.isEmpty()) return texto == null ? "" : texto;
        String t = PEM.matcher(texto).replaceAll("-----CHAVE PRIVADA OCULTA-----");
        t = AUTH.matcher(t).replaceAll("$1" + MASCARA);
        t = BEARER.matcher(t).replaceAll("$1" + MASCARA);
        t = URL_SENHA.matcher(t).replaceAll("$1" + MASCARA + "$3");
        t = CHAVE_VALOR.matcher(t).replaceAll("$1" + MASCARA);
        t = CONHECIDOS.matcher(t).replaceAll(MASCARA);
        return t;
    }
}
