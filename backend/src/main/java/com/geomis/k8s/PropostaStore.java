package com.geomis.k8s;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistência das propostas. O painel e o chat só acessam por dono; o agendador e a Ponte têm métodos próprios. */
public interface PropostaStore {
    /** Grava e devolve com o número. Lança {@code DuplicateKeyException} se o recurso já tem proposta em aberto. */
    Proposta criar(Proposta p);

    Optional<Proposta> porId(String owner, long id);

    /** {@code historico} = false: as em aberto; true: as encerradas. Mais novas primeiro. */
    List<Proposta> listar(String owner, boolean historico, int limite);

    /** Só o agendador usa: as em aberto de todos os donos. */
    List<Proposta> abertas();

    /** pendente → aplicando, só se não expirou. Uso único: quem chegar segundo recebe false. */
    boolean reivindicar(String owner, long id, String quem, String canal, Instant agora);

    /** Muda o status só se ainda é {@code de}. */
    boolean mudar(String owner, long id, String de, String para, String quem, String canal, String detalhe, Instant agora);

    /** Resultado da aplicação (de aplicando para o status final). Não sobrescreve um rollout já informado. */
    void concluir(long id, String status, String rollout, String detalhe);

    /** Resultado do rollout informado pela Ponte do cluster {@code clusterId}. */
    boolean rollout(long clusterId, long id, String estado, String detalhe);

    /** Aplicações enviadas desde {@code desde} (para o limite por hora). */
    int escritasDesde(String owner, long clusterId, Instant desde);

    /** Rollouts sem notícia desde antes de {@code antes} viram "sem_resposta". */
    void encerrarRollouts(Instant antes);
}
