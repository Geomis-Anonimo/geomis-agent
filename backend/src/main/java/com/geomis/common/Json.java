package com.geomis.common;

import java.util.List;
import java.util.Map;

/**
 * Navegação segura em JSON já convertido para Map/List.
 * Não depende da versão do Jackson (o Spring Boot 4 usa Jackson 3).
 */
public final class Json {
    private Json() {}

    /** Segue as chaves; devolve null se algum passo não existir. Índice numérico acessa listas. */
    public static Object at(Object root, String... path) {
        Object cur = root;
        for (String key : path) {
            if (cur instanceof Map<?, ?> m) {
                cur = m.get(key);
            } else if (cur instanceof List<?> l && key.matches("\\d+")) {
                int i = Integer.parseInt(key);
                cur = i < l.size() ? l.get(i) : null;
            } else {
                return null;
            }
            if (cur == null) return null;
        }
        return cur;
    }

    public static String str(Object root, String... path) {
        Object v = at(root, path);
        return v instanceof String s ? s : null;
    }

    public static boolean bool(Object root, String... path) {
        return at(root, path) instanceof Boolean b && b;
    }

    public static List<?> list(Object root, String... path) {
        return at(root, path) instanceof List<?> l ? l : List.of();
    }
}
