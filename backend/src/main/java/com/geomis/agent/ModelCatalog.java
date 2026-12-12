package com.geomis.agent;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Apelidos de modelo aceitos em /definir-modelo. Sem dependência de Spring.
 * Para atualizar a versão de um modelo, mude só aqui.
 */
public final class ModelCatalog {
    private ModelCatalog() {}

    public record Choice(String alias, String provider, String model, String label) {}

    private static final Pattern MODEL_ID = Pattern.compile("^[a-z0-9][a-z0-9.\\-]{1,62}$");
    /** Ids do OpenRouter e afins têm barra (openai/gpt-4o-mini). */
    private static final Pattern COMPAT_MODEL_ID = Pattern.compile("^[a-z0-9][a-z0-9._:/\\-]{1,62}$");

    private static final Map<String, Choice> ALIASES = new LinkedHashMap<>();
    static {
        add("sonnet", "claude", "claude-sonnet-5-5", "Claude Sonnet 5.5 (padrão, equilibrado)");
        add("opus", "claude", "claude-opus-5-5", "Claude Opus 5.5 (tarefas difíceis)");
        add("fable", "claude", "claude-fable-5-2", "Claude Fable 5.2 (o mais forte, gasta mais)");
        add("haiku", "claude", "claude-haiku-5-5", "Claude Haiku 5.5 (rápido e econômico)");
        // model null = o agente usa OPENAI_MODEL do .env
        add("gpt", "openai", null, "OpenAI (modelo definido em OPENAI_MODEL)");
        // model null = o modelo cadastrado junto com a chave (Configurações → Chaves de IA)
        add("compat", "compat", null, "Provedor compatível (OpenRouter e afins; modelo da sua chave)");
    }

    private static void add(String alias, String provider, String model, String label) {
        ALIASES.put(alias, new Choice(alias, provider, model, label));
    }

    public static Map<String, Choice> all() {
        return java.util.Collections.unmodifiableMap(ALIASES);
    }

    /**
     * Aceita um apelido (sonnet, gpt...) ou um id explícito com provedor (claude:claude-opus-5-5, openai:gpt-x).
     */
    public static Optional<Choice> resolve(String input) {
        if (input == null) return Optional.empty();
        String v = input.trim().toLowerCase(Locale.ROOT);
        if (ALIASES.containsKey(v)) return Optional.of(ALIASES.get(v));

        int colon = v.indexOf(':');
        if (colon > 0) {
            String provider = v.substring(0, colon);
            String model = v.substring(colon + 1);
            if ((provider.equals("claude") || provider.equals("openai")) && MODEL_ID.matcher(model).matches()) {
                return Optional.of(new Choice(v, provider, model, provider + " · " + model));
            }
            if (provider.equals("compat") && COMPAT_MODEL_ID.matcher(model).matches()) {
                return Optional.of(new Choice(v, provider, model, "compatível · " + model));
            }
        }
        return Optional.empty();
    }

    public static String helpText() {
        StringBuilder sb = new StringBuilder();
        ALIASES.values().forEach(c -> sb.append("\n• ").append(c.alias()).append(" — ").append(c.label()));
        sb.append("\n\nOu um id exato: /definir-modelo claude:<id> ou openai:<id> (provedor compatível: compat:<id>)");
        return sb.toString();
    }
}
