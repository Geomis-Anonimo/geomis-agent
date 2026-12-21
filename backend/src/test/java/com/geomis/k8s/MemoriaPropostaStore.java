package com.geomis.k8s;

import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.*;

/** Propostas em memória, com as mesmas condições do SQL do JdbcPropostaStore. */
class MemoriaPropostaStore implements PropostaStore {
    final Map<Long, Proposta> dados = new LinkedHashMap<>();
    long seq = 0;

    private static Proposta com(Proposta p, Long id, String status, String quem, String canal, Instant decidida, String rollout, String rd, String detalhe) {
        return new Proposta(id, p.owner(), p.clusterId(), p.clusterNome(), p.ambiente(), p.acao(), p.tipo(), p.namespace(), p.nome(), p.resumo(), p.diff(),
                p.hash(), p.resourceVersion(), p.caminhos(), p.parar(), p.origem(), p.pedidaPor(), status, quem, canal, p.criadaEm(), p.expiraEm(), decidida,
                rollout, rd, p.inverso(), p.desfazId(), detalhe);
    }

    public Proposta criar(Proposta p) {
        if (dados.values().stream().anyMatch(x -> x.aberta() && x.owner().equals(p.owner()) && x.clusterId() == p.clusterId()
                && x.tipo().equals(p.tipo()) && x.namespace().equals(p.namespace()) && x.nome().equals(p.nome())))
            throw new DuplicateKeyException("aberta");
        Proposta n = com(p, ++seq, p.status(), null, null, null, null, null, null);
        dados.put(n.id(), n);
        return n;
    }

    public Optional<Proposta> porId(String owner, long id) {
        return Optional.ofNullable(dados.get(id)).filter(p -> p.owner().equals(owner));
    }

    public List<Proposta> listar(String owner, boolean historico, int limite) {
        return dados.values().stream().filter(p -> p.owner().equals(owner) && p.aberta() != historico).limit(limite).toList();
    }

    public List<Proposta> abertas() {
        return dados.values().stream().filter(Proposta::aberta).toList();
    }

    public boolean reivindicar(String owner, long id, String quem, String canal, Instant agora) {
        Proposta p = porId(owner, id).orElse(null);
        if (p == null || !Proposta.PENDENTE.equals(p.status()) || !p.expiraEm().isAfter(agora)) return false;
        dados.put(id, com(p, id, Proposta.APLICANDO, quem, canal, agora, p.rollout(), p.rolloutDetalhe(), null));
        return true;
    }

    public boolean mudar(String owner, long id, String de, String para, String quem, String canal, String detalhe, Instant agora) {
        Proposta p = porId(owner, id).orElse(null);
        if (p == null || !p.status().equals(de)) return false;
        dados.put(id, com(p, id, para, quem, canal, agora, p.rollout(), p.rolloutDetalhe(), detalhe));
        return true;
    }

    public void concluir(long id, String status, String rollout, String detalhe) {
        Proposta p = dados.get(id);
        if (p == null || !Proposta.APLICANDO.equals(p.status())) return;
        dados.put(id, com(p, id, status, p.decididoPor(), p.canal(), p.decididaEm(), p.rollout() == null ? rollout : p.rollout(), p.rolloutDetalhe(), detalhe));
    }

    public boolean rollout(long clusterId, long id, String estado, String detalhe) {
        Proposta p = dados.get(id);
        if (p == null || p.clusterId() != clusterId) return false;
        if (!Proposta.APLICANDO.equals(p.status()) && !Proposta.APLICADA.equals(p.status())) return false;
        dados.put(id, com(p, id, p.status(), p.decididoPor(), p.canal(), p.decididaEm(), estado, detalhe, p.detalhe()));
        return true;
    }

    public int escritasDesde(String owner, long clusterId, Instant desde) {
        return (int) dados.values().stream().filter(p -> p.owner().equals(owner) && p.clusterId() == clusterId
                && Set.of(Proposta.APLICANDO, Proposta.APLICADA, Proposta.FALHOU).contains(p.status()) && p.decididaEm().isAfter(desde)).count();
    }

    public void encerrarRollouts(Instant antes) {}
}
