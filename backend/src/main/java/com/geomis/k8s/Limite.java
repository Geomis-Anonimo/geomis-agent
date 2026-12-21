package com.geomis.k8s;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Limite por janela deslizante de 1 minuto, em memória (revelação de Secrets e senha de configuração). */
final class Limite {
    private final Map<String, Deque<Instant>> usos = new ConcurrentHashMap<>();

    /** true = pode (e conta); false = estourou o limite. */
    boolean tentar(String chave, int maximo, Instant agora) {
        Deque<Instant> d = usos.computeIfAbsent(chave, k -> new ArrayDeque<>());
        synchronized (d) {
            while (!d.isEmpty() && Duration.between(d.peekFirst(), agora).compareTo(Duration.ofMinutes(1)) > 0) d.pollFirst();
            if (d.size() >= maximo) return false;
            d.addLast(agora);
            return true;
        }
    }
}
