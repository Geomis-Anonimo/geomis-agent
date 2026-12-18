package com.geomis.metricas;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Ponto único de registro do uso de IA (REGRAS.md 22.2). Chamado por quem fala com o agente (AgentClient).
 * Impacto mínimo: o registro roda em outra thread, com fila curta (cheia = descarta); qualquer falha vai só para o log
 * e a chamada de IA segue como se nada tivesse acontecido.
 */
@Component
public class MetricasColetor {
    private static final Logger log = LoggerFactory.getLogger(MetricasColetor.class);

    private final UsoIaStore store;
    private final PrecoService precos;
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2000), r -> {
                Thread t = new Thread(r, "metricas-coleta");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.DiscardPolicy());

    // Contadores do último intervalo, lidos pela sonda de infraestrutura (todas as contas somadas)
    private final AtomicLong chamadas = new AtomicLong();
    private final AtomicLong erros = new AtomicLong();
    private final AtomicLong latenciaTotal = new AtomicLong();

    public MetricasColetor(UsoIaStore store, PrecoService precos) {
        this.store = store;
        this.precos = precos;
    }

    /** Um instantâneo e zera: chamadas, erros e latência média (ms) desde a última leitura. */
    public record Janela(long chamadas, long erros, double latenciaMediaMs) {}

    public Janela drenar() {
        long c = chamadas.getAndSet(0), e = erros.getAndSet(0), l = latenciaTotal.getAndSet(0);
        return new Janela(c, e, c == 0 ? 0 : (double) l / c);
    }

    /**
     * @param custoReal custo informado pelo provedor; null se não veio
     * @param equivalente assinatura (Claude Code com a configuração do servidor): o custo é "equivalente"
     */
    public void registrar(String owner, String provedorConversa, String modelo, String origem, long tokensIn, long tokensOut,
                          long latenciaMs, String status, Double custoReal, boolean equivalente) {
        // A conversa fala "claude"; Configurações → Chaves de IA fala "anthropic": o painel usa o segundo
        String provedor = "claude".equals(provedorConversa) ? "anthropic" : provedorConversa;
        try {
            chamadas.incrementAndGet();
            if (!"ok".equals(status)) erros.incrementAndGet();
            latenciaTotal.addAndGet(Math.max(0, latenciaMs));
            Instant quando = Instant.now();
            executor.execute(() -> {
                try {
                    CustoIa.Resultado c = CustoIa.calcular(precos.lista(), modelo, tokensIn, tokensOut, custoReal, equivalente);
                    store.gravar(new UsoIa(owner, provedor, modelo, origem, Math.max(0, tokensIn), Math.max(0, tokensOut),
                            Math.max(0, latenciaMs), status, c.usd(), c.tipo(), quando));
                } catch (RuntimeException e) {
                    log.warn("Não consegui registrar o uso de IA: {}", e.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException e) {
            log.warn("Não consegui registrar o uso de IA: {}", e.getClass().getSimpleName());
        }
    }
}
