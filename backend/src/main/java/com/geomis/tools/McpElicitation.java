package com.geomis.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Política de resposta às elicitations (modo form) do servidor MCP. REGRAS.md 12.5. */
public final class McpElicitation {
    private static final Set<String> POSITIVE = Set.of("approve", "approved", "accept", "allow", "confirm", "yes",
            "proceed", "continue", "ok", "delete", "sim", "aprovar", "confirmar", "permitir", "excluir");
    private static final Set<String> NEGATIVE = Set.of("deny", "decline", "reject", "cancel", "no", "abort", "stop",
            "não", "nao", "negar", "recusar", "cancelar", "not");

    private McpElicitation() {}

    /** Ação que o dono já aprovou (#approvalId): a aprovação vale como confirmação. */
    public static McpClient.ElicitationHandler approved(Long approvalId) {
        String who = approvalId == null ? "dono" : "auto por aprovação #" + approvalId;
        return (message, schema) -> {
            McpClient.ElicitationDecision d = fill(schema);
            return new McpClient.ElicitationDecision(d.action(), d.content(),
                    d.note() == null ? "confirmado por " + who : d.note());
        };
    }

    /** Ação sem aprovação: nunca aceita sozinha; vira pedido de aprovação do dono. */
    public static McpClient.ElicitationHandler unapproved() {
        return (message, schema) -> new McpClient.ElicitationDecision("decline", null, "sem aprovação do dono");
    }

    private record Opt(Object value, String title) {}

    private static Set<String> words(String s) {
        Set<String> w = new java.util.HashSet<>();
        for (String t : s.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}]+")) if (!t.isEmpty()) w.add(t);
        return w;
    }

    private static boolean has(Set<String> bag, Opt o) {
        Set<String> w = words(String.valueOf(o.value()));
        w.addAll(words(o.title()));
        w.retainAll(bag);
        return !w.isEmpty();
    }

    /** Opções de um campo (enum + enumNames, oneOf/anyOf com const + title); vazio se não for escolha. */
    @SuppressWarnings("unchecked")
    private static List<Opt> options(Map<String, Object> def) {
        List<Opt> out = new ArrayList<>();
        if (def.get("enum") instanceof List<?> en) {
            List<?> names = def.get("enumNames") instanceof List<?> n ? n : List.of();
            for (int i = 0; i < en.size(); i++) {
                out.add(new Opt(en.get(i), i < names.size() ? String.valueOf(names.get(i)) : ""));
            }
            return out;
        }
        for (String k : List.of("oneOf", "anyOf")) {
            if (def.get(k) instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> m && m.containsKey("const")) {
                        out.add(new Opt(m.get("const"), m.get("title") == null ? "" : String.valueOf(m.get("title"))));
                    }
                }
                return out;
            }
        }
        return out;
    }

    private static String describe(List<Opt> opts) {
        List<String> l = new ArrayList<>();
        for (Opt o : opts) l.add(o.title().isEmpty() ? String.valueOf(o.value()) : o.value() + " (" + o.title() + ")");
        return String.join(", ", l);
    }

    private static boolean negativeDefault(Object d) {
        return d instanceof Boolean b ? !b : d instanceof String s && !words(s).stream().noneMatch(NEGATIVE::contains);
    }

    private static McpClient.ElicitationDecision ambiguous(String why) {
        return new McpClient.ElicitationDecision("cancel", null, "ambíguo: " + why);
    }

    /**
     * Preenche o formulário escolhendo a opção de aprovação (lista positiva × negativa), true nos booleanos
     * obrigatórios e o default não negativo; campos opcionais ficam vazios. Se não der para decidir, cancela
     * (nunca chuta). O resultado é validado contra o schema.
     */
    @SuppressWarnings("unchecked")
    static McpClient.ElicitationDecision fill(Map<String, Object> schema) {
        Map<String, Object> props = schema != null && schema.get("properties") instanceof Map<?, ?> p
                ? (Map<String, Object>) p : Map.of();
        List<Object> required = schema != null && schema.get("required") instanceof List<?> r ? (List<Object>) r : List.of();
        Map<String, Object> content = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : props.entrySet()) {
            Map<String, Object> def = e.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            if (!required.contains(e.getKey())) continue;
            String key = e.getKey();
            List<Opt> opts = options(def);
            Object dflt = def.get("default");
            if (!opts.isEmpty()) {
                List<Opt> notNeg = opts.stream().filter(o -> !has(NEGATIVE, o)).toList();
                List<Opt> pos = notNeg.stream().filter(o -> has(POSITIVE, o)).toList();
                if (pos.size() == 1) content.put(key, pos.get(0).value());
                else if (pos.isEmpty() && notNeg.size() == 1) content.put(key, notNeg.get(0).value());
                else return ambiguous("campo " + key + " sem opção clara de aprovar; opções: " + describe(opts));
            } else if ("boolean".equals(def.get("type"))) {
                content.put(key, Boolean.TRUE);
            } else if (dflt != null && !negativeDefault(dflt)) {
                content.put(key, dflt);
            } else {
                return ambiguous("campo obrigatório sem como inferir: " + key);
            }
        }
        String err = validate(schema, content);
        if (err != null) return ambiguous("conteúdo inválido para o schema: " + err);
        return new McpClient.ElicitationDecision("accept", content, null);
    }

    /** Confere tipos, enum e required do schema plano. Devolve o problema ou null. */
    @SuppressWarnings("unchecked")
    static String validate(Map<String, Object> schema, Map<String, Object> content) {
        Map<String, Object> props = schema != null && schema.get("properties") instanceof Map<?, ?> p
                ? (Map<String, Object>) p : Map.of();
        if (schema != null && schema.get("required") instanceof List<?> req) {
            for (Object k : req) if (!content.containsKey(String.valueOf(k))) return "falta " + k;
        }
        for (Map.Entry<String, Object> e : content.entrySet()) {
            if (!(props.get(e.getKey()) instanceof Map<?, ?> dm)) continue;
            Map<String, Object> def = (Map<String, Object>) dm;
            Object v = e.getValue();
            Object type = def.get("type");
            boolean ok = type == null
                    || "string".equals(type) && v instanceof String
                    || "boolean".equals(type) && v instanceof Boolean
                    || "number".equals(type) && v instanceof Number
                    || "integer".equals(type) && v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue());
            if (!ok) return "tipo de " + e.getKey();
            List<Opt> opts = options(def);
            if (!opts.isEmpty() && opts.stream().noneMatch(o -> String.valueOf(o.value()).equals(String.valueOf(v)))) {
                return "valor fora das opções em " + e.getKey();
            }
        }
        return null;
    }
}
