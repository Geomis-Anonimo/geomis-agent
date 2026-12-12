package com.geomis.usuarios;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Quem está agindo agora (e-mail do usuário). É a base do isolamento entre usuários (REGRAS.md 19):
 * toda entidade com {@code @TenantId} só enxerga e grava linhas deste usuário.
 *
 * Quem define:
 *  - requisição do painel: {@link AtualFilter}, a partir do JWT;
 *  - ferramenta do agente: o usuário que mandou a mensagem (guardado na execução, RunRegistry);
 *  - WhatsApp: o dono da instância que recebeu a mensagem;
 *  - tarefas em segundo plano: propagado pelo TaskDecorator dos executores.
 * Sem usuário definido = SISTEMA (agendadores): enxerga tudo e só deve gravar dentro de {@link #como}.
 */
public final class Atual {
    /** Tenant "raiz" do Hibernate: sem filtro. Nunca é um e-mail válido. */
    public static final String SISTEMA = "*";
    private static final ThreadLocal<String> EMAIL = new ThreadLocal<>();

    private Atual() {}

    public static Optional<String> opcional() {
        return Optional.ofNullable(EMAIL.get());
    }

    /** O usuário atual; erro se não houver (código que só faz sentido com alguém logado). */
    public static String email() {
        String e = EMAIL.get();
        if (e == null) throw new IllegalStateException("Sem usuário no contexto.");
        return e;
    }

    public static String tenant() {
        String e = EMAIL.get();
        return e == null ? SISTEMA : e;
    }

    /** Roda como o usuário informado e devolve o contexto anterior ao terminar. */
    public static <T> T como(String email, Supplier<T> fn) {
        if (email == null || email.isBlank() || SISTEMA.equals(email)) throw new IllegalArgumentException("Usuário inválido.");
        String antes = EMAIL.get();
        EMAIL.set(email);
        try {
            return fn.get();
        } finally {
            restaurar(antes);
        }
    }

    public static void como(String email, Runnable fn) {
        como(email, () -> { fn.run(); return null; });
    }

    /** Roda sem usuário (enxerga todos). Só para agendadores e rotinas do sistema. */
    public static <T> T sistema(Supplier<T> fn) {
        String antes = EMAIL.get();
        EMAIL.remove();
        try {
            return fn.get();
        } finally {
            restaurar(antes);
        }
    }

    static void definir(String email) { EMAIL.set(email); }
    static void limpar() { EMAIL.remove(); }

    private static void restaurar(String antes) {
        if (antes == null) EMAIL.remove();
        else EMAIL.set(antes);
    }

    /** Para executores: captura o usuário de quem agendou e reaplica na outra thread. */
    public static Runnable propagar(Runnable r) {
        String quem = EMAIL.get();
        return () -> {
            String antes = EMAIL.get();
            if (quem == null) EMAIL.remove(); else EMAIL.set(quem);
            try {
                r.run();
            } finally {
                restaurar(antes);
            }
        };
    }
}
