package com.geomis.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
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
        add("gemini", "gemini", "gemini-2.5-pro", "Google Gemini 2.5 Pro (chave do Gemini)");
        add("deepseek", "deepseek", "deepseek-chat", "DeepSeek Chat (chave do DeepSeek)");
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
            if ((provider.equals("claude") || provider.equals("openai") || provider.equals("gemini") || provider.equals("deepseek"))
                    && MODEL_ID.matcher(model).matches()) {
                // Mesmo modelo de um apelido (claude:claude-opus-5-5 = opus): fica o apelido, para o seletor reconhecer
                for (Choice c : ALIASES.values()) {
                    if (provider.equals(c.provider()) && model.equals(c.model())) return Optional.of(c);
                }
                return Optional.of(new Choice(v, provider, model, friendlyName(provider, model)));
            }
            if (provider.equals("compat") && COMPAT_MODEL_ID.matcher(model).matches()) {
                return Optional.of(new Choice(v, provider, model, "compatível · " + model));
            }
        }
        return Optional.empty();
    }

    // ---------- esforço (Baixo, Médio, Alto, Extra, Max) ----------

    /** Níveis do app, do menor para o maior. Cada provedor tem o seu parâmetro nativo (o agente faz o mapeamento). */
    public static final List<String> EFFORTS = List.of("baixo", "medio", "alto", "extra", "max");

    /** "Médio", "medio", "MAX"... -> nível do app; vazio se não existe. */
    public static Optional<String> normalizeEffort(String input) {
        if (input == null) return Optional.empty();
        String v = java.text.Normalizer.normalize(input.trim().toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return EFFORTS.contains(v) ? Optional.of(v) : Optional.empty();
    }

    public static String effortLabel(String effort) {
        return switch (effort == null ? "" : effort) {
            case "baixo" -> "Baixo";
            case "medio" -> "Médio";
            case "alto" -> "Alto";
            case "extra" -> "Extra";
            case "max" -> "Max";
            default -> "";
        };
    }

    private static final Pattern CLAUDE_FAMILY = Pattern.compile("^claude-(opus|sonnet|fable)-(\\d+)(?:-(\\d+))?");
    private static final Pattern OPENAI_GPT5 = Pattern.compile("^gpt-5(?:\\.(\\d+))?(?:$|-)");
    private static final Pattern GEMINI_VERSION = Pattern.compile("^gemini-(\\d+)(?:\\.(\\d+))?");
    private static final Pattern OPENAI_O = Pattern.compile("^o\\d");

    /**
     * Níveis de esforço que o modelo aceita. Vazio = sem suporte (o seletor de esforço some).
     * Tabela conservadora: o que não conhecemos fica sem esforço. Ajuste aqui quando um provedor liberar mais.
     * <ul>
     *   <li>Claude (Agent SDK, parâmetro effort): Opus/Sonnet/Fable 5+ aceitam os cinco níveis; 4.x, só os três primeiros;
     *       Haiku e modelos antigos, nenhum.</li>
     *   <li>OpenAI (reasoning.effort): modelos de raciocínio (o1, o3, gpt-5...) aceitam baixo/médio/alto; o gpt-5.2+ também
     *       aceita Extra (xhigh). Modelos sem raciocínio (gpt-4o, gpt-4.1...), nenhum.</li>
     *   <li>Gemini (reasoning_effort da API compatível): modelos 2.5 e 3+ aceitam baixo/médio/alto. Extra e Max não existem lá.</li>
     *   <li>DeepSeek: sem níveis (deepseek-reasoner já raciocina; deepseek-chat não). Seletor de esforço escondido.</li>
     *   <li>compat e modelo "padrão do servidor" (sem id): nenhum.</li>
     * </ul>
     */
    public static List<String> supportedEfforts(String provider, String model) {
        if (provider == null || model == null) return List.of();
        String m = model.toLowerCase(Locale.ROOT);
        if (provider.equals("claude")) {
            Matcher f = CLAUDE_FAMILY.matcher(m);
            if (!f.find()) return List.of();
            int major = Integer.parseInt(f.group(2));
            if (major >= 5) return EFFORTS;
            if (major == 4) return EFFORTS.subList(0, 3);
            return List.of();
        }
        if (provider.equals("gemini")) {
            Matcher g = GEMINI_VERSION.matcher(m);
            if (g.find() && (Integer.parseInt(g.group(1)) >= 3 || (Integer.parseInt(g.group(1)) == 2 && g.group(2) != null && Integer.parseInt(g.group(2)) >= 5))) {
                return EFFORTS.subList(0, 3);
            }
            return List.of();
        }
        if (provider.equals("openai")) {
            if (m.contains("chat-latest") || m.contains("-chat")) return List.of();
            Matcher g = OPENAI_GPT5.matcher(m);
            if (g.find()) {
                int minor = g.group(1) == null ? 0 : Integer.parseInt(g.group(1));
                return minor >= 2 ? EFFORTS.subList(0, 4) : EFFORTS.subList(0, 3);
            }
            if (OPENAI_O.matcher(m).find()) return EFFORTS.subList(0, 3);
        }
        return List.of();
    }

    /** O nível mais próximo do desejado entre os aceitos (empate: o mais baixo). Null se não há desejado, ou nenhum é aceito. */
    public static String nearestEffort(String wanted, List<String> supported) {
        if (wanted == null || supported == null || supported.isEmpty()) return null; // sem escolha = padrão do modelo
        int w = EFFORTS.indexOf(wanted);
        if (w < 0) return null;
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String s : supported) {
            int d = Math.abs(EFFORTS.indexOf(s) - w);
            if (d < bestDist) { best = s; bestDist = d; }
        }
        return best;
    }

    // ---------- lista fixa (reserva quando a API do provedor não responde) e nomes amigáveis ----------

    public record Listed(String id, String label) {}

    /** Reserva do Claude: os modelos dos apelidos acima. */
    public static List<Listed> fallbackModels(String provider) {
        List<Listed> out = new ArrayList<>();
        if (provider.equals("claude")) {
            for (Choice c : ALIASES.values()) if (c.provider().equals("claude")) out.add(new Listed(c.model(), friendlyName("claude", c.model())));
        } else if (provider.equals("openai")) {
            for (String id : List.of("gpt-5.2", "gpt-5.1", "gpt-5", "gpt-5-mini", "gpt-5-nano", "gpt-4.1", "gpt-4.1-mini",
                    "gpt-4o", "gpt-4o-mini", "o3", "o4-mini")) out.add(new Listed(id, friendlyName("openai", id)));
        } else if (provider.equals("gemini")) {
            for (String id : List.of("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.5-flash-lite")) out.add(new Listed(id, friendlyName("gemini", id)));
        } else if (provider.equals("deepseek")) {
            for (String id : List.of("deepseek-chat", "deepseek-reasoner")) out.add(new Listed(id, friendlyName("deepseek", id)));
        }
        return out;
    }

    // ---------- imagem ----------

    /**
     * O modelo lê imagem? Tabela conservadora: o que não conhecemos não recebe imagem (o texto vai sozinho, sem erro).
     * Claude 3+ e Gemini: sim. OpenAI: gpt-4o, gpt-4.1, gpt-5 e a família o (menos os "mini" antigos do o1/o3-mini).
     * DeepSeek, compat e "padrão do servidor" (sem id): não.
     */
    public static boolean supportsImages(String provider, String model) {
        if (provider == null || model == null) return false;
        String m = model.toLowerCase(Locale.ROOT);
        return switch (provider) {
            case "claude" -> m.startsWith("claude-") && !m.startsWith("claude-2") && !m.startsWith("claude-instant");
            case "gemini" -> m.startsWith("gemini-");
            case "openai" -> (m.startsWith("gpt-4o") || m.startsWith("gpt-4.1") || m.startsWith("gpt-5") || m.startsWith("gpt-4-turbo")
                    || m.matches("^o(1|3|4)(-.*)?$")) && !m.startsWith("o1-mini") && !m.startsWith("o3-mini");
            default -> false;
        };
    }

    /** Nome curto para o seletor: o nome amigável do modelo; sem id (gpt, compat), o rótulo do apelido. */
    public static String shortLabel(Choice c) {
        return c.model() != null ? friendlyName(c.provider(), c.model()) : c.label();
    }

    /** claude-opus-5-5 -> "Claude Opus 5.5"; gpt-4o-mini -> "GPT-4o mini". */
    public static String friendlyName(String provider, String id) {
        if (id == null) return "";
        String m = id.replaceAll("-\\d{8}$", "");
        if (provider.equals("claude")) {
            Matcher f = Pattern.compile("^claude-(opus|sonnet|fable|haiku)-(\\d+)(?:-(\\d{1,2}))?$").matcher(m);
            if (f.matches()) {
                String fam = f.group(1).substring(0, 1).toUpperCase(Locale.ROOT) + f.group(1).substring(1);
                return "Claude " + fam + " " + f.group(2) + (f.group(3) != null ? "." + f.group(3) : "");
            }
            return m;
        }
        if (provider.equals("gemini") && m.startsWith("gemini-")) {
            StringBuilder sb = new StringBuilder("Gemini");
            for (String part : m.substring(7).split("-")) {
                sb.append(' ').append(part.isEmpty() ? part : part.substring(0, 1).toUpperCase(Locale.ROOT) + part.substring(1));
            }
            return sb.toString();
        }
        if (provider.equals("deepseek")) {
            return switch (m) {
                case "deepseek-chat" -> "DeepSeek Chat";
                case "deepseek-reasoner" -> "DeepSeek Reasoner (raciocínio)";
                default -> m;
            };
        }
        if (m.startsWith("gpt-")) {
            String[] parts = m.substring(4).split("-");
            StringBuilder sb = new StringBuilder("GPT-").append(parts[0]);
            for (int i = 1; i < parts.length; i++) sb.append(' ').append(parts[i]);
            return sb.toString();
        }
        return m;
    }

    private static final Pattern NOT_CHAT = Pattern.compile(
            "embed|whisper|tts|audio|realtime|transcribe|image|dall-e|moderation|search|davinci|babbage|instruct|sora|computer-use|codex|deep-research|omni-moderation|vision-preview");
    private static final Pattern DATED = Pattern.compile("-\\d{4}-\\d{2}-\\d{2}$|-\\d{4}$");

    /** Só modelos de chat/texto: sem embeddings, áudio, imagem, moderação, busca, nem versões com data. */
    public static boolean isChatModel(String provider, String id) {
        if (id == null || !MODEL_ID.matcher(id).matches()) return false;
        String m = id.toLowerCase(Locale.ROOT);
        if (provider.equals("claude")) return m.startsWith("claude-");
        if (provider.equals("openai")) {
            if (!(m.startsWith("gpt-") || OPENAI_O.matcher(m).find())) return false;
            return !NOT_CHAT.matcher(m).find() && !DATED.matcher(m).find();
        }
        if (provider.equals("gemini")) {
            return m.startsWith("gemini-") && !GEMINI_NOT_CHAT.matcher(m).find() && !GEMINI_DATED.matcher(m).find();
        }
        if (provider.equals("deepseek")) return m.equals("deepseek-chat") || m.equals("deepseek-reasoner");
        return false;
    }

    private static final Pattern GEMINI_NOT_CHAT = Pattern.compile(
            "embed|aqa|imagen|tts|image|live|audio|robotics|computer-use|learnlm|veo|vision|exp");
    private static final Pattern GEMINI_DATED = Pattern.compile("-\\d{3}$|-\\d{2}-\\d{2}$|-\\d{4}$");

    public static String helpText() {
        StringBuilder sb = new StringBuilder();
        ALIASES.values().forEach(c -> sb.append("\n• ").append(c.alias()).append(" — ").append(c.label()));
        sb.append("\n\nOu um id exato: /definir-modelo claude:<id>, openai:<id>, gemini:<id> ou deepseek:<id> (provedor compatível: compat:<id>)");
        return sb.toString();
    }
}
