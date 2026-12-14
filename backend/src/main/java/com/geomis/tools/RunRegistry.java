package com.geomis.tools;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Execuções em andamento. O runId vai para o agente junto com a lista de ferramentas;
 * o agente só consegue chamar ferramentas daquela lista, durante aquela execução,
 * até um limite de chamadas (corta laços infinitos do modelo).
 * actor = e-mail de quem mandou a mensagem: as ferramentas agem no espaço dele (REGRAS.md 19).
 */
public class RunRegistry {
    public static final int MAX_CALLS_PER_RUN = 25;
    public static final Duration TTL = Duration.ofMinutes(15);

    public record Run(String id, String actor, String conversationId, String channel, String provider, String model,
                      Set<String> toolKeys, Instant expiresAt, AtomicInteger calls) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final Clock clock;

    public RunRegistry(Clock clock) {
        this.clock = clock;
    }

    public Run open(String actor, String conversationId, String channel, String provider, String model, Set<String> toolKeys) {
        purge();
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        Run run = new Run(HexFormat.of().formatHex(b), actor, conversationId, channel, provider, model,
                Set.copyOf(toolKeys), clock.instant().plus(TTL), new AtomicInteger());
        runs.put(run.id(), run);
        return run;
    }

    public void close(String runId) {
        if (runId != null) runs.remove(runId);
    }

    /** Run válido e ainda no prazo. */
    public Optional<Run> find(String runId) {
        if (runId == null) return Optional.empty();
        Run r = runs.get(runId);
        if (r == null) return Optional.empty();
        if (clock.instant().isAfter(r.expiresAt())) {
            runs.remove(runId);
            return Optional.empty();
        }
        return Optional.of(r);
    }

    /** Execução em andamento desta conversa, de quem mandou (botão "Parar" do chat). */
    public Optional<Run> byConversation(String actor, String conversationId) {
        purge();
        return runs.values().stream()
                .filter(r -> r.actor().equals(actor) && r.conversationId().equals(conversationId))
                .findFirst();
    }

    /** Conta uma chamada; false quando passou do limite. */
    public static boolean tryCall(Run run) {
        return run.calls().incrementAndGet() <= MAX_CALLS_PER_RUN;
    }

    void purge() {
        Instant now = clock.instant();
        runs.values().removeIf(r -> now.isAfter(r.expiresAt()));
    }

    int size() { return runs.size(); }
}
