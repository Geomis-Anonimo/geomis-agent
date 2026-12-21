package com.geomis.k8s;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistência dos clusters. Tudo é filtrado pelo dono (e-mail) na própria consulta (REGRAS.md 19). */
public interface ClusterStore {
    record Auditoria(long id, String quem, String origem, String acao, String detalhe, Instant em, String clusterNome) {}

    Cluster criar(Cluster c);

    Optional<Cluster> porId(String owner, long id);

    List<Cluster> listar(String owner);

    /** Só a Ponte usa: o dono ainda não é conhecido; o hash do token é que identifica o cluster. */
    Optional<Cluster> porTokenHash(String hash);

    /** Só o agendador da janela usa: todos os clusters de todos os donos (nenhum dado volta ao painel por aqui). */
    List<Cluster> listarTodos();

    /** Atualiza os dados e o token do cluster do dono. */
    void atualizar(Cluster c);

    boolean remover(String owner, long id);

    void definirPadrao(String owner, Long idOuNull);

    void marcarConexao(long id, Instant quando, Integer pingMs);

    void auditar(String owner, Long clusterId, String clusterNome, String quem, String origem, String acao, String detalhe);

    List<Auditoria> auditoria(String owner, Long clusterId, int limite);
}
