package com.geomis.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Bloqueia força bruta: N falhas na janela bloqueiam o e-mail até a janela passar. */
public class LoginRateLimiter {
    private final int maxFailures;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    public LoginRateLimiter(int maxFailures, Duration window, Clock clock) {
        this.maxFailures = maxFailures;
        this.window = window;
        this.clock = clock;
    }

    public boolean isBlocked(String email) {
        Deque<Instant> q = failures.get(key(email));
        if (q == null) return false;
        synchronized (q) {
            prune(q);
            return q.size() >= maxFailures;
        }
    }

    public void recordFailure(String email) {
        Deque<Instant> q = failures.computeIfAbsent(key(email), k -> new ArrayDeque<>());
        synchronized (q) {
            prune(q);
            q.addLast(clock.instant());
        }
    }

    public void reset(String email) {
        failures.remove(key(email));
    }

    private void prune(Deque<Instant> q) {
        Instant limit = clock.instant().minus(window);
        while (!q.isEmpty() && q.peekFirst().isBefore(limit)) q.pollFirst();
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
