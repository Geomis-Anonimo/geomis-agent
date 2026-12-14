package com.geomis.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Política de resposta às elicitations (modo form) do servidor MCP. REGRAS.md 12.5. */
public final class McpElicitation {
    private static final Pattern CONFIRM = Pattern.compile("(?i)^(confirm\\w*|approv\\w*|proceed|ok|yes|agree\\w*)$");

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
        return (message, schema) -> new McpClient.ElicitationDecision("cancel", null, "sem aprovação do dono");
    }

    /** Preenche o formulário com defaults e booleanos de confirmação; cancela se faltar dado que não dá para inferir. */
    @SuppressWarnings("unchecked")
    static McpClient.ElicitationDecision fill(Map<String, Object> schema) {
        Map<String, Object> props = schema != null && schema.get("properties") instanceof Map<?, ?> p
                ? (Map<String, Object>) p : Map.of();
        List<Object> required = schema != null && schema.get("required") instanceof List<?> r ? (List<Object>) r : List.of();
        Map<String, Object> content = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Object> e : props.entrySet()) {
            Map<String, Object> def = e.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            boolean req = required.contains(e.getKey());
            if (def.get("default") != null) {
                content.put(e.getKey(), def.get("default"));
            } else if ("boolean".equals(def.get("type")) && (req || CONFIRM.matcher(e.getKey()).matches())) {
                content.put(e.getKey(), Boolean.TRUE);
            } else if (req) {
                missing.add(e.getKey());
            }
        }
        if (!missing.isEmpty()) {
            return new McpClient.ElicitationDecision("cancel", null, "campos: " + String.join(", ", missing));
        }
        return new McpClient.ElicitationDecision("accept", content, null);
    }
}
