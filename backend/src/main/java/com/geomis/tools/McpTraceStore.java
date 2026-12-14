package com.geomis.tools;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Diagnóstico TEMPORÁRIO das trocas com servidores MCP (REGRAS.md 12.5). Desligado por padrão.
 * Liga por servidor (botão na tela MCPs ou MCP_TRACE_SERVER=<prefixo>); desliga sozinho em 1 h ou 50 trocas.
 * Só em memória, buffer circular de 50 por servidor, apagado 24 h depois da última troca.
 * Nada vai para o log da aplicação. Authorization/tokens/segredos são mascarados antes de guardar.
 */
@Component
public class McpTraceStore {
    static final int MAX_ENTRIES = 50;
    static final int MAX_BODY = 8 * 1024;
    static final Duration ACTIVE_FOR = Duration.ofHours(1);
    static final Duration RETENTION = Duration.ofHours(24);

    public record Entry(OffsetDateTime at, String path, String direction, String method, String id, Integer status,
                        String protocolVersion, String sessionId, String body) {}

    public record Status(boolean active, int count, OffsetDateTime expiresAt) {}

    private static final class Trace {
        final ArrayDeque<Entry> ring = new ArrayDeque<>();
        Instant expiresAt;
        int recorded; // trocas gravadas desde que foi ligado
        Instant lastWrite = Instant.now();

        boolean active(Instant now) { return now.isBefore(expiresAt) && recorded < MAX_ENTRIES; }
    }

    private final Map<Long, Trace> traces = new ConcurrentHashMap<>();
    private final Set<Long> envUsed = ConcurrentHashMap.newKeySet();
    private final Function<String, String> env;

    public McpTraceStore() { this(System::getenv); }

    McpTraceStore(Function<String, String> env) { this.env = env; }

    /** Liga por 1 h / 50 trocas (recomeça do zero). */
    public void enable(long serverId) {
        Trace t = new Trace();
        t.expiresAt = Instant.now().plus(ACTIVE_FOR);
        traces.put(serverId, t);
    }

    public void clear(long serverId) { traces.remove(serverId); }

    /** O servidor está sendo diagnosticado agora? A flag de ambiente liga uma única vez por processo. */
    public boolean active(long serverId, String slug) {
        String flag = env.apply("MCP_TRACE_SERVER");
        if (flag != null && !flag.isBlank() && flag.trim().equals(slug) && envUsed.add(serverId) && !traces.containsKey(serverId)) {
            enable(serverId);
        }
        Trace t = traces.get(serverId);
        return t != null && t.active(Instant.now());
    }

    public void record(long serverId, Entry e) {
        Trace t = traces.get(serverId);
        if (t == null) return;
        synchronized (t) {
            if (!t.active(Instant.now())) return;
            if (t.ring.size() >= MAX_ENTRIES) t.ring.pollFirst();
            t.ring.addLast(e);
            t.recorded++;
            t.lastWrite = Instant.now();
        }
    }

    public List<Entry> list(long serverId) {
        Trace t = traces.get(serverId);
        if (t == null) return List.of();
        synchronized (t) { return new ArrayList<>(t.ring); }
    }

    public Status status(long serverId) {
        Trace t = traces.get(serverId);
        if (t == null) return new Status(false, 0, null);
        synchronized (t) {
            return new Status(t.active(Instant.now()), t.ring.size(),
                    t.expiresAt.atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime());
        }
    }

    /** Apaga o que passou de 24 h da última troca (ou do momento em que foi ligado, se nada foi gravado). */
    @Scheduled(fixedDelay = 600_000, initialDelay = 600_000)
    public void cleanup() {
        Instant limit = Instant.now().minus(RETENTION);
        Set<Long> old = new HashSet<>();
        traces.forEach((id, t) -> { synchronized (t) { if (t.lastWrite.isBefore(limit)) old.add(id); } });
        old.forEach(traces::remove);
    }

    // ---------- máscara e corte ----------

    /** Corpo para guardar: segredos mascarados e no máximo 8 KB. */
    static String sanitize(String body) {
        if (body == null) return "";
        String t = body
                .replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+", "$1***")
                .replaceAll("(?i)(\"?(?:authorization|access_token|refresh_token|id_token|client_secret|client_id|api[_-]?key|token|code|code_verifier)\"?\\s*[:=]\\s*)\"[^\"]*\"", "$1\"***\"")
                .replaceAll("(?i)((?:access_token|refresh_token|client_secret|code|code_verifier|token)=)[^&\\s]+", "$1***");
        return t.length() <= MAX_BODY ? t : t.substring(0, MAX_BODY) + "…[cortado]";
    }
}
