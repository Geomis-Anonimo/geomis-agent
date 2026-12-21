package com.geomis.k8s;

import java.time.Instant;
import java.util.List;

/** Um cluster cadastrado. {@code tokenHash} nunca sai do backend. Vazio em namespaces = todos, menos os de sistema. */
public record Cluster(Long id, String owner, String nome, String ambiente, String descricao, List<String> namespaces,
                      List<String> tipos, List<String> ips, String tokenHash, String tokenFim, boolean revogado,
                      boolean padrao, Instant ultimaConexao, Integer pingMs, Instant criadoEm, Janela janela, Segredos segredos, Escrita escrita) {

    /** Sem janela (sempre ligado) e sem permissões de Secrets. */
    public Cluster(Long id, String owner, String nome, String ambiente, String descricao, List<String> namespaces,
                   List<String> tipos, List<String> ips, String tokenHash, String tokenFim, boolean revogado,
                   boolean padrao, Instant ultimaConexao, Integer pingMs, Instant criadoEm) {
        this(id, owner, nome, ambiente, descricao, namespaces, tipos, ips, tokenHash, tokenFim, revogado, padrao,
                ultimaConexao, pingMs, criadoEm, Janela.SEMPRE, Segredos.NENHUM, Escrita.DESLIGADA);
    }

    /** Sem permissões de escrita. */
    public Cluster(Long id, String owner, String nome, String ambiente, String descricao, List<String> namespaces,
                   List<String> tipos, List<String> ips, String tokenHash, String tokenFim, boolean revogado,
                   boolean padrao, Instant ultimaConexao, Integer pingMs, Instant criadoEm, Janela janela, Segredos segredos) {
        this(id, owner, nome, ambiente, descricao, namespaces, tipos, ips, tokenHash, tokenFim, revogado, padrao,
                ultimaConexao, pingMs, criadoEm, janela, segredos, Escrita.DESLIGADA);
    }

    public Cluster comId(long novo) {
        return new Cluster(novo, owner, nome, ambiente, descricao, namespaces, tipos, ips, tokenHash, tokenFim, revogado, padrao,
                ultimaConexao, pingMs, criadoEm, janela, segredos, escrita);
    }

    public Cluster comToken(String hash, String fim, boolean revogado) {
        return new Cluster(id, owner, nome, ambiente, descricao, namespaces, tipos, ips, hash, fim, revogado, padrao,
                ultimaConexao, pingMs, criadoEm, janela, segredos, escrita);
    }

    public Cluster comDados(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips,
                            Janela janela, Segredos segredos, Escrita escrita) {
        return new Cluster(id, owner, nome, ambiente, descricao, namespaces, tipos, ips, tokenHash, tokenFim, revogado, padrao,
                ultimaConexao, pingMs, criadoEm, janela, segredos, escrita);
    }

    /** Tem token ativo (gerado e não revogado). */
    public boolean temTokenAtivo() {
        return tokenHash != null && !revogado;
    }
}
