package com.geomis.k8s;

import java.time.Instant;
import java.util.*;

/** Store em memória só para os testes; filtra por dono igual ao SQL do JdbcClusterStore. */
class MemoriaClusterStore implements ClusterStore {
    final Map<Long, Cluster> dados = new LinkedHashMap<>();
    final List<String> auditoria = new ArrayList<>();
    long seq = 0;

    public Cluster criar(Cluster c) {
        Cluster n = c.comId(++seq);
        dados.put(n.id(), n);
        return n;
    }
    public Optional<Cluster> porId(String owner, long id) {
        return Optional.ofNullable(dados.get(id)).filter(c -> c.owner().equals(owner));
    }
    public List<Cluster> listar(String owner) {
        return dados.values().stream().filter(c -> c.owner().equals(owner)).toList();
    }
    public List<Cluster> listarTodos() {
        return List.copyOf(dados.values());
    }
    public Optional<Cluster> porTokenHash(String hash) {
        return dados.values().stream().filter(c -> hash.equals(c.tokenHash())).findFirst();
    }
    public void atualizar(Cluster c) {
        if (dados.containsKey(c.id()) && dados.get(c.id()).owner().equals(c.owner())) dados.put(c.id(), c);
    }
    public boolean remover(String owner, long id) {
        return porId(owner, id).isPresent() && dados.remove(id) != null;
    }
    public void definirPadrao(String owner, Long id) {
        dados.replaceAll((k, c) -> !c.owner().equals(owner) ? c : new Cluster(c.id(), c.owner(), c.nome(), c.ambiente(), c.descricao(),
                c.namespaces(), c.tipos(), c.ips(), c.tokenHash(), c.tokenFim(), c.revogado(), id != null && id.equals(c.id()),
                c.ultimaConexao(), c.pingMs(), c.criadoEm(), c.janela(), c.segredos(), c.escrita()));
    }
    public void marcarConexao(long id, Instant quando, Integer ping) {
        Cluster c = dados.get(id);
        if (c != null) dados.put(id, new Cluster(c.id(), c.owner(), c.nome(), c.ambiente(), c.descricao(), c.namespaces(), c.tipos(), c.ips(),
                c.tokenHash(), c.tokenFim(), c.revogado(), c.padrao(), quando, ping, c.criadoEm(), c.janela(), c.segredos(), c.escrita()));
    }
    public void auditar(String owner, Long clusterId, String clusterNome, String quem, String origem, String acao, String detalhe) {
        auditoria.add(owner + "|" + clusterNome + "|" + quem + "|" + origem + "|" + acao + "|" + detalhe);
    }
    public List<Auditoria> auditoria(String owner, Long clusterId, int limite) {
        return List.of();
    }
}
