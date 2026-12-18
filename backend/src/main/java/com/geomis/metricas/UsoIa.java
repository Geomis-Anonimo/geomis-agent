package com.geomis.metricas;

import java.time.Instant;

/**
 * Uma chamada de IA (REGRAS.md 22.2). Só contagens e metadados: nunca o texto da mensagem, do prompt, da resposta
 * nem chave. status: ok | erro | 429 | timeout. custoTipo: estimado | real | eq | sem_preco.
 */
public record UsoIa(String owner, String provedor, String modelo, String origem, long tokensIn, long tokensOut,
                    long latenciaMs, String status, Double custoUsd, String custoTipo, Instant quando) {

    public boolean erro() { return !"ok".equals(status); }
}
