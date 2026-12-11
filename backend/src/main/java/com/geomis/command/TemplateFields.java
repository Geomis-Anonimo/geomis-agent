package com.geomis.command;

import com.geomis.common.Text;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lê um modelo "Campo: valor" enviado pelo WhatsApp. Sem Spring.
 * - Rótulos comparados sem acento, maiúscula, espaço e pontuação ("Título:" = "titulo").
 * - O que vem entre parênteses no rótulo é dica e é ignorado ("Projeto (opcional):").
 * - Linhas sem rótulo conhecido continuam o campo anterior (mensagem/descrição com várias linhas).
 */
public final class TemplateFields {
    private TemplateFields() {}

    public static boolean hasHeader(String text, String header) {
        return text != null && Text.key(firstLine(text)).equals(Text.key(header));
    }

    /** @param labels chaves normalizadas aceitas (ex.: "titulo", "squad"); devolve chave -> valor (só as presentes). */
    public static Map<String, String> parse(String text, List<String> labels) {
        Map<String, StringBuilder> out = new LinkedHashMap<>();
        String current = null;
        boolean headerSkipped = false;
        for (String line : text.split("\\R")) {
            if (!headerSkipped) {
                if (line.isBlank()) continue;
                headerSkipped = true; // primeira linha não vazia é o cabeçalho
                continue;
            }
            int idx = line.indexOf(':');
            String key = idx > 0 ? Text.key(line.substring(0, idx).replaceAll("\\(.*?\\)", "")) : null;
            if (key != null && labels.contains(key)) {
                current = key;
                out.put(key, new StringBuilder(line.substring(idx + 1).trim()));
            } else if (current != null && !line.isBlank()) {
                StringBuilder sb = out.get(current);
                if (sb.length() > 0) sb.append('\n');
                sb.append(line.trim());
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        out.forEach((k, v) -> result.put(k, v.toString().trim()));
        return result;
    }

    public static String firstLine(String text) {
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) return line;
        }
        return "";
    }
}
