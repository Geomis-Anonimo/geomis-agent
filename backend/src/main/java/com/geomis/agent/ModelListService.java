package com.geomis.agent;

import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Lista de modelos de chat de cada provedor (REGRAS.md 11.2). Vem da API do provedor (quem chama é o agente, que
 * tem as chaves do servidor; a chave do usuário vai só na requisição), com cache de algumas horas.
 * Se a API não responde, ou o acesso não permite listar (assinatura do Claude, sem chave de API), vale a lista
 * fixa do ModelCatalog. Só modelos de chat/texto; nunca a chave aparece em log ou resposta.
 */
@Service
public class ModelListService {
    private static final Logger log = LoggerFactory.getLogger(ModelListService.class);

    static final Duration TTL = Duration.ofHours(6);
    /** Falhou: tenta de novo mais cedo, sem martelar o provedor. */
    static final Duration TTL_FALHA = Duration.ofMinutes(10);
    static final int MAX_MODELS = 40;

    /** dynamic = veio da API do provedor; false = lista fixa de reserva. */
    public record Source(List<ModelCatalog.Listed> models, boolean dynamic) {}

    /** Resposta crua do agente: ids (e nomes, se o provedor dá) de tudo que a conta enxerga. */
    public record Raw(List<RawModel> models, boolean available) {}
    public record RawModel(String id, String name) {}

    /** Quem busca a lista (o agente). Separado para testar sem rede. */
    @FunctionalInterface
    interface Fetcher {
        Raw fetch(String provider, String auth, String apiKey);
    }

    private record Entry(Source source, long expiresAt) {}

    private final Fetcher fetcher;
    private final Clock clock;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @Autowired
    public ModelListService(GeomisProperties props) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(3));
        rf.setReadTimeout(Duration.ofSeconds(15));
        RestClient http = RestClient.builder().baseUrl(props.agentUrl()).requestFactory(rf)
                .defaultHeader("X-Internal-Token", props.internalToken()).build();
        this.fetcher = (provider, auth, apiKey) -> {
            Map<String, Object> body = new HashMap<>();
            body.put("provider", provider);
            body.put("auth", auth);
            if (apiKey != null) body.put("apiKey", apiKey);
            return http.post().uri("/v1/models").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(Raw.class);
        };
        this.clock = Clock.systemUTC();
    }

    ModelListService(Fetcher fetcher, Clock clock) {
        this.fetcher = fetcher;
        this.clock = clock;
    }

    /**
     * @param provider claude | openai | gemini | deepseek
     * @param auth     owner | apikey | server-apikey (como em CredencialService.Acesso)
     * @param owner    e-mail de quem pede: a lista feita com a chave de alguém não é reaproveitada por outro usuário
     */
    public Source list(String provider, String auth, String apiKey, String owner) {
        if (!Set.of("claude", "openai", "gemini", "deepseek").contains(provider)) return new Source(List.of(), false);
        String key = provider + "|" + ("apikey".equals(auth) ? owner : "servidor");
        long now = clock.millis();
        Entry hit = cache.get(key);
        if (hit != null && hit.expiresAt() > now) return hit.source();

        Source src;
        long ttl;
        try {
            Raw raw = fetcher.fetch(provider, auth, apiKey);
            List<ModelCatalog.Listed> models = raw == null || !raw.available() || raw.models() == null ? List.of() : filtrar(provider, raw.models());
            if (models.isEmpty()) {
                src = new Source(ModelCatalog.fallbackModels(provider), false);
                ttl = TTL_FALHA.toMillis();
            } else {
                src = new Source(models, true);
                ttl = TTL.toMillis();
            }
        } catch (Exception e) {
            log.warn("Lista de modelos de {} indisponível ({}); usando a lista fixa", provider, e.getClass().getSimpleName());
            src = new Source(ModelCatalog.fallbackModels(provider), false);
            ttl = TTL_FALHA.toMillis();
        }
        cache.put(key, new Entry(src, now + ttl));
        return src;
    }

    /** Só chat/texto, sem repetidos, ordenado (mais novos primeiro no Claude; gpt antes de o* na OpenAI). */
    static List<ModelCatalog.Listed> filtrar(String provider, List<RawModel> raw) {
        Comparator<String> order = provider.equals("openai")
                ? Comparator.comparing((String id) -> id.startsWith("gpt-") ? 0 : 1).thenComparing(Comparator.reverseOrder())
                : Comparator.<String>naturalOrder().reversed();
        List<String> ids = raw.stream().filter(m -> m != null && m.id() != null)
                .map(m -> m.id().toLowerCase(java.util.Locale.ROOT))
                .filter(id -> ModelCatalog.isChatModel(provider, id))
                .distinct().sorted(order).limit(MAX_MODELS).toList();
        return ids.stream().map(id -> new ModelCatalog.Listed(id, ModelCatalog.friendlyName(provider, id)))
                .collect(Collectors.toCollection(ArrayList::new));
    }
}
