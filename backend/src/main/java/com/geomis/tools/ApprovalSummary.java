package com.geomis.tools;

import java.util.List;
import java.util.Map;

/**
 * Resumo legível de uma ação que espera aprovação (projeto, tipo, título…), para o dono saber o que está aprovando
 * sem ler o JSON. Só monta texto simples; nunca inclui credenciais. Ferramentas sem resumo próprio devolvem null.
 */
final class ApprovalSummary {
    private ApprovalSummary() {}

    static String of(String toolKey, String argsJson) {
        if (toolKey == null || !toolKey.startsWith(McpServerService.AZURE_SLUG + "__")) return null;
        Map<String, Object> a;
        try {
            a = MiniJson.parseObject(argsJson);
        } catch (RuntimeException e) {
            return null;
        }
        return switch (toolKey.substring(McpServerService.AZURE_SLUG.length() + 2)) {
            case "criar_work_item" -> "Criar work item" + only(a) + " — " + item(a, true);
            case "criar_work_items_lote" -> lote(a);
            case "atualizar_work_item" -> "Atualizar work item #" + txt(a.get("id")) + " — " + changes(a);
            case "comentar_work_item" -> "Comentar no work item #" + txt(a.get("id")) + ": " + cut(txt(a.get("texto")), 100);
            default -> null;
        };
    }

    private static String only(Map<String, Object> a) {
        return Boolean.TRUE.equals(a.get("validar_apenas")) ? " (só validar)" : "";
    }

    private static String item(Map<String, Object> a, boolean withProject) {
        StringBuilder sb = new StringBuilder();
        if (withProject && !txt(a.get("projeto")).isEmpty()) sb.append("Projeto: ").append(txt(a.get("projeto"))).append(" · ");
        sb.append("Tipo: ").append(txt(a.get("tipo")).isEmpty() ? "?" : txt(a.get("tipo")))
                .append(" · Título: ").append(cut(txt(a.get("titulo")), 100));
        for (String[] k : new String[][]{{"responsavel", "Responsável"}, {"iteracao", "Iteração"}, {"prioridade", "Prioridade"}}) {
            if (!txt(a.get(k[0])).isEmpty()) sb.append(" · ").append(k[1]).append(": ").append(cut(txt(a.get(k[0])), 40));
        }
        if (a.get("campos_extras") instanceof Map<?, ?> m && !m.isEmpty()) {
            sb.append(" · Extras: ").append(m.entrySet().stream().limit(4).map(e -> shortName(String.valueOf(e.getKey())) + "=" + cut(txt(e.getValue()), 20))
                    .reduce((x, y) -> x + ", " + y).orElse(""));
        }
        return sb.toString();
    }

    private static String lote(Map<String, Object> a) {
        StringBuilder sb = new StringBuilder("Criar lote");
        sb.append(only(a));
        List<?> its = a.get("itens") instanceof List<?> l ? l : List.of();
        sb.append(" de ").append(its.size()).append(" item(ns)");
        if (!txt(a.get("projeto")).isEmpty()) sb.append(" no projeto ").append(txt(a.get("projeto")));
        int n = 0;
        for (Object o : its) {
            if (!(o instanceof Map<?, ?> m)) continue;
            @SuppressWarnings("unchecked") Map<String, Object> it = (Map<String, Object>) m;
            if (++n > 10) {
                sb.append("\n… e mais ").append(its.size() - 10);
                break;
            }
            sb.append("\n").append(n).append(". ").append(item(it, false));
        }
        return sb.toString();
    }

    private static String changes(Map<String, Object> a) {
        List<String> c = new java.util.ArrayList<>();
        for (String k : new String[]{"estado", "responsavel", "titulo", "iteracao", "prioridade", "tags"}) {
            if (a.get(k) != null) c.add(k + ": " + cut(txt(a.get(k)), 40));
        }
        if (a.get("descricao") != null) c.add("descrição");
        if (a.get("campos_extras") instanceof Map<?, ?> m && !m.isEmpty()) c.add("extras: " + m.keySet().stream().limit(4).map(x -> shortName(String.valueOf(x))).reduce((x, y) -> x + ", " + y).orElse(""));
        return String.join(" · ", c);
    }

    private static String shortName(String ref) {
        return ref.substring(ref.lastIndexOf('.') + 1);
    }

    private static String txt(Object o) {
        return o == null ? "" : String.valueOf(o).replaceAll("\\s+", " ").trim();
    }

    private static String cut(String s, int max) {
        return ToolPolicy.summarize(s, max);
    }
}
