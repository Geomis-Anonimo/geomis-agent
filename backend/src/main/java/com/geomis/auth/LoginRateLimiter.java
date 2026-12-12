package com.geomis.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bloqueia força bruta com espera progressiva: a cada {@code maxFailures} erros seguidos, o e-mail fica bloqueado
 * pelo próximo prazo da lista (ex.: 5 erros = 10 min; mais 5 = 30 min; depois, 30 min a cada 5).
 * Acertar zera tudo. Sem erro por {@link #ESQUECE} a contagem também zera.
 * Enquanto bloqueado, as tentativas são recusadas antes de conferir senha ou código (nem contam).
 */
public class LoginRateLimiter {
    /** Depois disso sem nenhum erro, o e-mail volta ao primeiro prazo. */
    static final Duration ESQUECE = Duration.ofHours(24);
    /** Acima disso, a limpeza tira os registros parados (bots testando muitos e-mails não enchem a memória). */
    static final int LIMPAR_ACIMA_DE = 10_000;

    private static final class Estado {
        int erros;          // erros desde o último bloqueio
        int bloqueios;      // quantos bloqueios já levou
        Instant ate = Instant.MIN;
        Instant ultimo = Instant.MIN;
    }

    private final int maxFailures;
    private final List<Duration> prazos;
    private final Clock clock;
    private final Map<String, Estado> estados = new ConcurrentHashMap<>();

    /** prazos: espera do 1º bloqueio, do 2º...; o último se repete. */
    public LoginRateLimiter(int maxFailures, List<Duration> prazos, Clock clock) {
        if (maxFailures < 1 || prazos.isEmpty()) throw new IllegalArgumentException("Limite inválido");
        this.maxFailures = maxFailures;
        this.prazos = List.copyOf(prazos);
        this.clock = clock;
    }

    /** Um prazo só, sempre igual. */
    public LoginRateLimiter(int maxFailures, Duration block, Clock clock) {
        this(maxFailures, List.of(block), clock);
    }

    public boolean isBlocked(String email) {
        return restante(email).isPresent();
    }

    /** Quanto falta para liberar; vazio se não está bloqueado. */
    public Optional<Duration> restante(String email) {
        Estado e = estados.get(key(email));
        if (e == null) return Optional.empty();
        synchronized (e) {
            Instant agora = clock.instant();
            return agora.isBefore(e.ate) ? Optional.of(Duration.between(agora, e.ate)) : Optional.empty();
        }
    }

    public void recordFailure(String email) {
        Instant agora = clock.instant();
        if (estados.size() > LIMPAR_ACIMA_DE) limpar(agora);
        Estado e = estados.computeIfAbsent(key(email), k -> new Estado());
        synchronized (e) {
            if (agora.isBefore(e.ate)) return; // bloqueado: a tentativa já foi recusada
            if (e.ultimo.plus(ESQUECE).isBefore(agora)) {
                e.erros = 0;
                e.bloqueios = 0;
            }
            e.ultimo = agora;
            if (++e.erros >= maxFailures) {
                e.ate = agora.plus(prazos.get(Math.min(e.bloqueios, prazos.size() - 1)));
                e.bloqueios++;
                e.erros = 0;
            }
        }
    }

    public void reset(String email) {
        estados.remove(key(email));
    }

    private void limpar(Instant agora) {
        estados.entrySet().removeIf(en -> {
            Estado e = en.getValue();
            synchronized (e) {
                return !agora.isBefore(e.ate) && e.ultimo.plus(ESQUECE).isBefore(agora);
            }
        });
    }

    /** "10 min", "1 min" (arredonda para cima). */
    public static String minutos(Duration d) {
        long m = Math.max(1, (d.toSeconds() + 59) / 60);
        return m + " min";
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
