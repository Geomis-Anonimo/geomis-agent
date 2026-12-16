package com.geomis.agent;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Diagnóstico TEMPORÁRIO do chat (REGRAS.md 11.4), no mesmo molde do diagnóstico dos MCPs (12.5).
 * Desligado por padrão. Cada usuário liga o próprio (1 h, depois desliga sozinho) e só vê os próprios registros.
 * Só em memória: um registro por chamada ao provedor, no máximo 200 por usuário, apagado 24 h depois de gravado
 * (ou antes, se o dono apagar). Nada vai para o log da aplicação.
 * Guarda contagens e nomes (provedor, modelo, endereço sem chave, ferramentas, tamanho do prompt, status HTTP, eventos
 * do stream, finish_reason, nomes das ferramentas pedidas e o erro resumido). Nunca a chave, os segredos (&lt;secret_n&gt;)
 * nem o conteúdo das mensagens: tudo passa por {@link #sanitize}.
 */
@Component
public class ChatDiagStore {
    static final int MAX_ENTRIES = 200;
    static final int MAX_TEXT = 400;
    static final int MAX_TOOL_NAMES = 40;
    static final Duration ACTIVE_FOR = Duration.ofHours(1);
    static final Duration RETENTION = Duration.ofHours(24);

    public record Entry(OffsetDateTime at, String provider, String model, String endpoint, boolean stream,
                        int toolsOffered, int toolsSent, int promptChars, Integer status, Map<String, Integer> events,
                        String finishReason, List<String> toolCalls, int rounds, String outcome, String error) {}

    public record Status(boolean active, int count, OffsetDateTime expiresAt) {}

    private static final class State {
        Instant expiresAt = Instant.EPOCH;
        final ArrayDeque<Entry> ring = new ArrayDeque<>();
    }

    private final Map<String, State> users = new ConcurrentHashMap<>();
    private final Clock clock;

    public ChatDiagStore() { this(Clock.systemUTC()); }

    ChatDiagStore(Clock clock) { this.clock = clock; }

    /** Liga por 1 h (religar recomeça a hora; os registros já gravados ficam). */
    public Status enable(String user) {
        State s = users.computeIfAbsent(user, u -> new State());
        synchronized (s) { s.expiresAt = clock.instant().plus(ACTIVE_FOR); }
        return status(user);
    }

    public Status disable(String user) {
        State s = users.get(user);
        if (s != null) synchronized (s) { s.expiresAt = Instant.EPOCH; }
        return status(user);
    }

    public boolean active(String user) {
        State s = users.get(user);
        if (s == null) return false;
        synchronized (s) { return clock.instant().isBefore(s.expiresAt); }
    }

    /** Apaga os registros do usuário (o diagnóstico continua ligado ou desligado como estava). */
    public void clear(String user) {
        State s = users.get(user);
        if (s != null) synchronized (s) { s.ring.clear(); }
    }

    /** Grava uma chamada ao provedor, se o diagnóstico do usuário estiver ligado. {@code diag} é o resumo vindo do agente. */
    public void record(String user, String provider, String model, Map<String, Object> diag, String apiKey) {
        if (!active(user)) return;
        State s = users.get(user);
        if (s == null) return;
        Entry e = toEntry(clock.instant(), provider, model, diag, apiKey);
        synchronized (s) {
            if (s.ring.size() >= MAX_ENTRIES) s.ring.pollFirst();
            s.ring.addLast(e);
        }
    }

    /** Registros do usuário, mais novos primeiro; {@code provider} vazio = todos. */
    public List<Entry> list(String user, String provider) {
        State s = users.get(user);
        if (s == null) return List.of();
        Instant limit = clock.instant().minus(RETENTION);
        List<Entry> out = new ArrayList<>();
        synchronized (s) {
            s.ring.removeIf(e -> e.at().toInstant().isBefore(limit));
            for (Entry e : s.ring) {
                if (provider == null || provider.isBlank() || provider.equals(e.provider())) out.add(e);
            }
        }
        java.util.Collections.reverse(out);
        return out;
    }

    public Status status(String user) {
        State s = users.get(user);
        if (s == null) return new Status(false, 0, null);
        synchronized (s) {
            boolean on = clock.instant().isBefore(s.expiresAt);
            return new Status(on, s.ring.size(),
                    on ? s.expiresAt.atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime() : null);
        }
    }

    /** Apaga o que passou de 24 h e esquece usuários sem nada guardado. */
    @Scheduled(fixedDelay = 600_000, initialDelay = 600_000)
    public void cleanup() {
        Instant now = clock.instant();
        Instant limit = now.minus(RETENTION);
        users.forEach((u, s) -> {
            synchronized (s) {
                s.ring.removeIf(e -> e.at().toInstant().isBefore(limit));
                if (s.ring.isEmpty() && !now.isBefore(s.expiresAt)) users.remove(u, s);
            }
        });
    }

    // ---------- conversão e máscara ----------

    @SuppressWarnings("unchecked")
    static Entry toEntry(Instant now, String provider, String model, Map<String, Object> diag, String apiKey) {
        Map<String, Object> d = diag == null ? Map.of() : diag;
        List<Map<String, Object>> rounds = new ArrayList<>();
        if (d.get("rounds") instanceof List<?> l) {
            for (Object o : l) if (o instanceof Map<?, ?> m) rounds.add((Map<String, Object>) m);
        }
        Map<String, Integer> events = new LinkedHashMap<>();
        List<String> tools = new ArrayList<>();
        Integer status = null;
        String finish = null;
        String error = text(d.get("error"), apiKey);
        for (Map<String, Object> r : rounds) {
            if (r.get("status") instanceof Number n) status = n.intValue();
            if (r.get("finishReason") instanceof String f) finish = nome(f, apiKey, 80);
            if (r.get("events") instanceof Map<?, ?> ev) {
                ev.forEach((k, v) -> {
                    if (k instanceof String ks && v instanceof Number n && events.size() < 30) events.merge(nome(ks, apiKey, 40), n.intValue(), Integer::sum);
                });
            }
            if (r.get("toolCalls") instanceof List<?> tc) {
                for (Object t : tc) if (t instanceof String ts && tools.size() < MAX_TOOL_NAMES) tools.add(nome(ts, apiKey, 80));
            }
            if (error == null && r.get("error") instanceof String re) error = sanitize(re, apiKey, MAX_TEXT);
        }
        String outcome = d.get("outcome") instanceof String o && List.of("ok", "vazio", "erro").contains(o) ? o : (error != null ? "erro" : "ok");
        return new Entry(now.atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime(),
                nome(provider, apiKey, 40), nome(model, apiKey, 100),
                text(d.get("endpoint"), apiKey), Boolean.TRUE.equals(d.get("stream")),
                num(d.get("toolsOffered")), num(d.get("toolsSent")), num(d.get("promptChars")),
                status, events, finish, tools, rounds.size(), outcome, error);
    }

    private static int num(Object o) { return o instanceof Number n ? Math.max(0, n.intValue()) : 0; }

    private static String text(Object o, String apiKey) { return o instanceof String s ? sanitize(s, apiKey, MAX_TEXT) : null; }

    /** Nome curto (ferramenta, evento, modelo): sem a regra de "token longo", que apagaria nomes de ferramenta compridos. */
    static String nome(String raw, String apiKey, int max) {
        if (raw == null) return null;
        String t = raw.replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
        if (apiKey != null && apiKey.length() >= 8) t = t.replace(apiKey, "[chave]");
        t = t.replaceAll("(?i)<secret_\\d+>", "[segredo]");
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    /** Uma linha, sem chave, Bearer, tokens longos nem {@code <secret_n>}, cortada em {@code max}. */
    static String sanitize(String raw, String apiKey, int max) {
        if (raw == null) return null;
        String t = raw.replaceAll("\\s+", " ").trim();
        if (apiKey != null && apiKey.length() >= 8) t = t.replace(apiKey, "[chave]");
        t = t.replaceAll("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+", "Bearer [chave]")
                .replaceAll("(?i)<secret_\\d+>", "[segredo]")
                .replaceAll("(?i)([?&](?:key|api[_-]?key|access_token)=)[^&\\s]+", "$1[chave]")
                .replaceAll("\\b(sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{16,}|[A-Za-z0-9_-]{32,})\\b", "[chave]");
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
