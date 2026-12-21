package com.geomis.k8s;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcPropostaStore implements PropostaStore {
    private static final String COLS = "id, owner, cluster_id, cluster_nome, ambiente, acao, tipo, namespace, nome, resumo, diff, diff_hash, "
            + "resource_version, caminhos, parar, origem, pedida_por, status, decidido_por, canal, criada_em, expira_em, decidida_em, "
            + "rollout, rollout_detalhe, inverso, desfaz_id, detalhe";
    private final JdbcTemplate jdbc;

    private static final RowMapper<Proposta> MAP = (rs, i) -> {
        long desfaz = rs.getLong("desfaz_id");
        Long desfazOuNull = rs.wasNull() ? null : desfaz;
        return new Proposta(rs.getLong("id"), rs.getString("owner"), rs.getLong("cluster_id"), rs.getString("cluster_nome"), rs.getString("ambiente"),
                rs.getString("acao"), rs.getString("tipo"), rs.getString("namespace"), rs.getString("nome"), rs.getString("resumo"),
                rs.getString("diff"), rs.getString("diff_hash"), rs.getString("resource_version"), rs.getString("caminhos"), rs.getBoolean("parar"),
                rs.getString("origem"), rs.getString("pedida_por"), rs.getString("status"), rs.getString("decidido_por"), rs.getString("canal"),
                instante(rs.getTimestamp("criada_em")), instante(rs.getTimestamp("expira_em")), instante(rs.getTimestamp("decidida_em")),
                rs.getString("rollout"), rs.getString("rollout_detalhe"), rs.getString("inverso"), desfazOuNull, rs.getString("detalhe"));
    };

    private static Instant instante(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    public JdbcPropostaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Proposta criar(Proposta p) {
        Long id = jdbc.queryForObject("INSERT INTO k8s_proposta (owner, cluster_id, cluster_nome, ambiente, acao, tipo, namespace, nome, resumo, diff, "
                        + "diff_hash, resource_version, caminhos, parar, origem, pedida_por, status, criada_em, expira_em, inverso, desfaz_id) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id", Long.class,
                p.owner(), p.clusterId(), p.clusterNome(), p.ambiente(), p.acao(), p.tipo(), p.namespace(), p.nome(), p.resumo(), p.diff(),
                p.hash(), p.resourceVersion(), p.caminhos(), p.parar(), p.origem(), p.pedidaPor(), p.status(),
                Timestamp.from(p.criadaEm()), Timestamp.from(p.expiraEm()), p.inverso(), p.desfazId());
        return porId(p.owner(), id).orElseThrow();
    }

    @Override
    public Optional<Proposta> porId(String owner, long id) {
        return jdbc.query("SELECT " + COLS + " FROM k8s_proposta WHERE owner = ? AND id = ?", MAP, owner, id).stream().findFirst();
    }

    @Override
    public List<Proposta> listar(String owner, boolean historico, int limite) {
        String filtro = historico ? "status NOT IN ('pendente','aplicando')" : "status IN ('pendente','aplicando')";
        return jdbc.query("SELECT " + COLS + " FROM k8s_proposta WHERE owner = ? AND " + filtro + " ORDER BY criada_em DESC, id DESC LIMIT ?", MAP, owner, limite);
    }

    @Override
    public List<Proposta> abertas() {
        return jdbc.query("SELECT " + COLS + " FROM k8s_proposta WHERE status IN ('pendente','aplicando')", MAP);
    }

    @Override
    public boolean reivindicar(String owner, long id, String quem, String canal, Instant agora) {
        return jdbc.update("UPDATE k8s_proposta SET status = 'aplicando', decidido_por = ?, canal = ?, decidida_em = ? "
                        + "WHERE owner = ? AND id = ? AND status = 'pendente' AND expira_em > ?",
                quem, canal, Timestamp.from(agora), owner, id, Timestamp.from(agora)) == 1;
    }

    @Override
    public boolean mudar(String owner, long id, String de, String para, String quem, String canal, String detalhe, Instant agora) {
        return jdbc.update("UPDATE k8s_proposta SET status = ?, decidido_por = COALESCE(?, decidido_por), canal = COALESCE(?, canal), detalhe = ?, decidida_em = ? "
                        + "WHERE owner = ? AND id = ? AND status = ?",
                para, quem, canal, cortar(detalhe, 300), Timestamp.from(agora), owner, id, de) == 1;
    }

    @Override
    public void concluir(long id, String status, String rollout, String detalhe) {
        jdbc.update("UPDATE k8s_proposta SET status = ?, rollout = COALESCE(rollout, ?), detalhe = ? WHERE id = ? AND status = 'aplicando'",
                status, rollout, cortar(detalhe, 300), id);
    }

    @Override
    public boolean rollout(long clusterId, long id, String estado, String detalhe) {
        return jdbc.update("UPDATE k8s_proposta SET rollout = ?, rollout_detalhe = ? WHERE id = ? AND cluster_id = ? "
                        + "AND status IN ('aplicando','aplicada') AND (rollout IS NULL OR rollout IN ('acompanhando','sem_resposta'))",
                estado, cortar(detalhe, 200), id, clusterId) == 1;
    }

    @Override
    public int escritasDesde(String owner, long clusterId, Instant desde) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM k8s_proposta WHERE owner = ? AND cluster_id = ? "
                + "AND status IN ('aplicando','aplicada','falhou') AND decidida_em > ?", Integer.class, owner, clusterId, Timestamp.from(desde));
        return n == null ? 0 : n;
    }

    @Override
    public void encerrarRollouts(Instant antes) {
        jdbc.update("UPDATE k8s_proposta SET rollout = 'sem_resposta' WHERE rollout = 'acompanhando' AND decidida_em < ?", Timestamp.from(antes));
    }

    private static String cortar(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }
}
