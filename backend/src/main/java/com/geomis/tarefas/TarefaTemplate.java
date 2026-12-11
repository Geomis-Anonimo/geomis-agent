package com.geomis.tarefas;

import com.geomis.command.TemplateFields;
import com.geomis.common.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Modelo de tarefa enviado pelo WhatsApp. Sem Spring: só lê e valida o texto. */
public final class TarefaTemplate {
    private TarefaTemplate() {}

    public static final String HEADER = "--Tarefa pelo Agente--";

    public static String blank(String titulo, String squadSugerido) {
        return HEADER + "\n"
                + "Título: " + (titulo == null ? "" : titulo) + "\n"
                + "Squad: " + (squadSugerido == null ? "" : squadSugerido) + "\n"
                + "Projeto (opcional): \n"
                + "Coluna: a fazer\n"
                + "Prioridade: média\n"
                + "Tags (opcional, separe por espaço): \n"
                + "Motivo do bloqueio (só se a coluna for bloqueado): \n"
                + "Descrição (opcional): ";
    }

    /** Campos lidos. squad/projeto ainda são texto: quem chama resolve para id. */
    public record Draft(String titulo, String squad, String projeto, String status, String prioridade,
                        List<String> tags, String motivoBloqueio, String descricao) {}

    public record Result(Draft draft, List<String> errors) {
        public boolean ok() { return errors.isEmpty(); }
    }

    private static final List<String> LABELS = List.of("titulo", "squad", "projeto", "coluna", "prioridade", "tags",
            "motivodobloqueio", "descricao");

    public static boolean matches(String text) {
        return TemplateFields.hasHeader(text, HEADER);
    }

    public static Result parse(String text) {
        List<String> errors = new ArrayList<>();
        Map<String, String> f = TemplateFields.parse(text, LABELS);

        String titulo = f.getOrDefault("titulo", "");
        if (titulo.isBlank()) errors.add("Preencha \"Título\".");
        else if (titulo.length() > 200) errors.add("Título com no máximo 200 caracteres.");

        String status = coluna(f.get("coluna"));
        if (status == null) errors.add("\"Coluna\" deve ser: a fazer, fazendo, bloqueado ou feito.");

        String prioridade = prioridade(f.get("prioridade"));
        if (prioridade == null) errors.add("\"Prioridade\" deve ser: baixa, média, alta ou urgente.");

        String motivo = blankToNull(f.get("motivodobloqueio"));
        if ("BLOQUEADO".equals(status) && motivo == null) errors.add("Coluna bloqueado exige \"Motivo do bloqueio\".");

        List<String> tags = new ArrayList<>();
        String rawTags = f.get("tags");
        if (rawTags != null && !rawTags.isBlank()) {
            tags.addAll(Arrays.stream(rawTags.split("[\\s,;]+")).map(t -> t.replaceFirst("^#", "")).filter(t -> !t.isBlank()).toList());
        }

        if (!errors.isEmpty()) return new Result(null, errors);
        return new Result(new Draft(titulo.trim(), blankToNull(f.get("squad")), blankToNull(f.get("projeto")), status,
                prioridade, tags, motivo, blankToNull(f.get("descricao"))), List.of());
    }

    /** "a fazer", "fazendo", "bloqueado", "feito" (ou o nome técnico). Vazio = A_FAZER. */
    public static String coluna(String raw) {
        String k = Text.key(raw == null ? "" : raw);
        return switch (k) {
            case "", "afazer", "todo", "fazer", "pendente" -> "A_FAZER";
            case "fazendo", "emandamento", "andamento", "doing" -> "FAZENDO";
            case "bloqueado", "bloqueada", "travado", "blocked" -> "BLOQUEADO";
            case "feito", "feita", "concluido", "concluida", "done" -> "FEITO";
            default -> null;
        };
    }

    public static String prioridade(String raw) {
        String k = Text.key(raw == null ? "" : raw);
        return switch (k) {
            case "", "media", "normal" -> "MEDIA";
            case "baixa" -> "BAIXA";
            case "alta" -> "ALTA";
            case "urgente" -> "URGENTE";
            default -> null;
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
