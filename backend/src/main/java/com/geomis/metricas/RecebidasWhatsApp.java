package com.geomis.metricas;

import java.util.concurrent.atomic.AtomicLong;

/** Conta as mensagens do WhatsApp recebidas desde a última leitura (todas as contas somadas). Só o número, nada do conteúdo. */
public final class RecebidasWhatsApp {
    private RecebidasWhatsApp() {}

    private static final AtomicLong total = new AtomicLong();

    public static void contar() {
        total.incrementAndGet();
    }

    static long drenar() {
        return total.getAndSet(0);
    }
}
