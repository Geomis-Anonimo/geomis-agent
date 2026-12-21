package com.geomis.k8s;

import java.time.Instant;

/**
 * Proposta de mudança no cluster (fase 3, REGRAS.md 24). {@code diff} é o diff JÁ MASCARADO (JSON). Não há valor de Secret em
 * campo nenhum: o pedido com os valores vive só na memória do {@link EscritaService} até aplicar ou expirar.
 */
public record Proposta(Long id, String owner, long clusterId, String clusterNome, String ambiente, String acao, String tipo,
                       String namespace, String nome, String resumo, String diff, String hash, String resourceVersion, String caminhos,
                       boolean parar, String origem, String pedidaPor, String status, String decididoPor, String canal,
                       Instant criadaEm, Instant expiraEm, Instant decididaEm, String rollout, String rolloutDetalhe,
                       String inverso, Long desfazId, String detalhe) {
    public static final String PENDENTE = "pendente";
    public static final String APLICANDO = "aplicando";
    public static final String APLICADA = "aplicada";
    public static final String RECUSADA = "recusada";
    public static final String EXPIRADA = "expirada";
    public static final String CONFLITO = "conflito";
    public static final String FALHOU = "falhou";

    public boolean aberta() {
        return PENDENTE.equals(status) || APLICANDO.equals(status);
    }

    public String recurso() {
        return tipo.substring(0, tipo.length() - 1) + "/" + nome;
    }
}
