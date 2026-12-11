package com.geomis.command;

import com.geomis.common.Text;

import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Decide se um texto é comando. Sem dependência de Spring.
 * Regra: só é comando quando a 1ª palavra é exatamente um comando cadastrado.
 */
public final class CommandResolver {
    private CommandResolver() {}

    /** Formato de comando: /palavra-palavra[-palavra...]. Caminhos e URLs nunca batem. */
    static final Pattern COMMAND_SHAPE = Pattern.compile("^/[a-z]+(-[a-z]+)+$");
    private static final int MAX_TYPO_DISTANCE = 4;

    public sealed interface Resolution permits Match, Typo, NotCommand {}
    /** Comando cadastrado. args = resto da mensagem (pode ser vazio). */
    public record Match(String name, String args) implements Resolution {}
    /** Tem formato de comando mas não existe. suggestion pode ser null. */
    public record Typo(String typed, String suggestion) implements Resolution {}
    /** Texto normal: segue para o agente. */
    public record NotCommand() implements Resolution {}

    public static Resolution resolve(String text, Collection<String> commandNames) {
        if (text == null) return new NotCommand();
        String trimmed = text.strip();
        if (!trimmed.startsWith("/")) return new NotCommand();

        String[] parts = trimmed.split("\\s+", 2);
        String first = parts[0].toLowerCase(Locale.ROOT);
        String args = parts.length > 1 ? parts[1].strip() : "";

        if (commandNames.contains(first)) return new Match(first, args);
        if (!COMMAND_SHAPE.matcher(first).matches()) return new NotCommand();

        String best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String name : commandNames) {
            int d = Text.levenshtein(first, name);
            if (d < bestDist) {
                bestDist = d;
                best = name;
            }
        }
        return new Typo(first, bestDist <= MAX_TYPO_DISTANCE ? best : null);
    }
}
