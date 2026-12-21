package com.geomis.k8s;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcClusterStore implements ClusterStore {
    private static final String COLS = "id, owner, nome, ambiente, descricao, namespaces, tipos, ips, token_hash, token_fim, revogado, padrao, ultima_conexao, ping_ms, criado_em, "
            + "janela_ativa, janela_dias, janela_inicio, janela_fim, janela_fuso, secrets_ns, secrets_revelar, "
            + "escrita_ligada, escrita_ns, escrita_acoes, max_replicas, max_escritas_hora";
    private final JdbcTemplate jdbc;

    private static final RowMapper<Cluster> MAP = (rs, i) -> {
        Timestamp uc = rs.getTimestamp("ultima_conexao");
        int ping = rs.getInt("ping_ms");
        Integer pingOuNull = rs.wasNull() ? null : ping;
        return new Cluster(rs.getLong("id"), rs.getString("owner"), rs.getString("nome"), rs.getString("ambiente"),
                rs.getString("descricao"), LeituraPolicy.lista(rs.getString("namespaces")), LeituraPolicy.lista(rs.getString("tipos")),
                LeituraPolicy.lista(rs.getString("ips")), rs.getString("token_hash"), rs.getString("token_fim"),
                rs.getBoolean("revogado"), rs.getBoolean("padrao"), uc == null ? null : uc.toInstant(),
                pingOuNull, rs.getTimestamp("criado_em").toInstant(),
                Janela.deCsv(rs.getBoolean("janela_ativa"), rs.getString("janela_dias"), rs.getString("janela_inicio"), rs.getString("janela_fim"), rs.getString("janela_fuso")),
                new Segredos(LeituraPolicy.lista(rs.getString("secrets_ns")), rs.getBoolean("secrets_revelar")),
                new Escrita(rs.getBoolean("escrita_ligada"), LeituraPolicy.lista(rs.getString("escrita_ns")), LeituraPolicy.lista(rs.getString("escrita_acoes")),
                        rs.getInt("max_replicas"), rs.getInt("max_escritas_hora")));
    };

    public JdbcClusterStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Cluster criar(Cluster c) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO k8s_cluster (owner, nome, ambiente, descricao, namespaces, tipos, ips, token_hash, token_fim, revogado, padrao, "
                            + "janela_ativa, janela_dias, janela_inicio, janela_fim, janela_fuso, secrets_ns, secrets_revelar, "
                            + "escrita_ligada, escrita_ns, escrita_acoes, max_replicas, max_escritas_hora) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            int n = 1;
            ps.setString(n++, c.owner());
            ps.setString(n++, c.nome());
            ps.setString(n++, c.ambiente());
            ps.setString(n++, c.descricao());
            ps.setString(n++, String.join(",", c.namespaces()));
            ps.setString(n++, String.join(",", c.tipos()));
            ps.setString(n++, String.join(",", c.ips()));
            ps.setString(n++, c.tokenHash());
            ps.setString(n++, c.tokenFim());
            ps.setBoolean(n++, c.revogado());
            ps.setBoolean(n++, c.padrao());
            ps.setBoolean(n++, c.janela().ativa());
            ps.setString(n++, c.janela().diasCsv());
            ps.setString(n++, c.janela().inicioTxt());
            ps.setString(n++, c.janela().fimTxt());
            ps.setString(n++, c.janela().fuso());
            ps.setString(n++, String.join(",", c.segredos().namespaces()));
            ps.setBoolean(n++, c.segredos().revelar());
            ps.setBoolean(n++, c.escrita().ligada());
            ps.setString(n++, String.join(",", c.escrita().namespaces()));
            ps.setString(n++, String.join(",", c.escrita().acoes()));
            ps.setInt(n++, c.escrita().maxReplicas());
            ps.setInt(n, c.escrita().maxPorHora());
            return ps;
        }, keys);
        Number id = (Number) keys.getKeys().get("id");
        return c.comId(id.longValue());
    }

    @Override
    public Optional<Cluster> porId(String owner, long id) {
        return jdbc.query("SELECT " + COLS + " FROM k8s_cluster WHERE owner = ? AND id = ?", MAP, owner, id).stream().findFirst();
    }

    @Override
    public List<Cluster> listar(String owner) {
        return jdbc.query("SELECT " + COLS + " FROM k8s_cluster WHERE owner = ? ORDER BY lower(nome)", MAP, owner);
    }

    @Override
    public List<Cluster> listarTodos() {
        return jdbc.query("SELECT " + COLS + " FROM k8s_cluster ORDER BY id", MAP);
    }

    @Override
    public Optional<Cluster> porTokenHash(String hash) {
        return jdbc.query("SELECT " + COLS + " FROM k8s_cluster WHERE token_hash = ?", MAP, hash).stream().findFirst();
    }

    @Override
    public void atualizar(Cluster c) {
        jdbc.update("UPDATE k8s_cluster SET nome=?, ambiente=?, descricao=?, namespaces=?, tipos=?, ips=?, token_hash=?, token_fim=?, revogado=?, "
                        + "janela_ativa=?, janela_dias=?, janela_inicio=?, janela_fim=?, janela_fuso=?, secrets_ns=?, secrets_revelar=?, "
                        + "escrita_ligada=?, escrita_ns=?, escrita_acoes=?, max_replicas=?, max_escritas_hora=? "
                        + "WHERE owner = ? AND id = ?",
                c.nome(), c.ambiente(), c.descricao(), String.join(",", c.namespaces()), String.join(",", c.tipos()),
                String.join(",", c.ips()), c.tokenHash(), c.tokenFim(), c.revogado(),
                c.janela().ativa(), c.janela().diasCsv(), c.janela().inicioTxt(), c.janela().fimTxt(), c.janela().fuso(),
                String.join(",", c.segredos().namespaces()), c.segredos().revelar(),
                c.escrita().ligada(), String.join(",", c.escrita().namespaces()), String.join(",", c.escrita().acoes()),
                c.escrita().maxReplicas(), c.escrita().maxPorHora(), c.owner(), c.id());
    }

    @Override
    public boolean remover(String owner, long id) {
        return jdbc.update("DELETE FROM k8s_cluster WHERE owner = ? AND id = ?", owner, id) > 0;
    }

    @Override
    public void definirPadrao(String owner, Long id) {
        jdbc.update("UPDATE k8s_cluster SET padrao = (id = ?) WHERE owner = ?", id == null ? -1L : id, owner);
    }

    @Override
    public void marcarConexao(long id, Instant quando, Integer pingMs) {
        jdbc.update("UPDATE k8s_cluster SET ultima_conexao = ?, ping_ms = ? WHERE id = ?", Timestamp.from(quando), pingMs, id);
    }

    @Override
    public void auditar(String owner, Long clusterId, String clusterNome, String quem, String origem, String acao, String detalhe) {
        jdbc.update("INSERT INTO k8s_auditoria (owner, cluster_id, cluster_nome, quem, origem, acao, detalhe) VALUES (?,?,?,?,?,?,?)",
                owner, clusterId, clusterNome, quem, origem, acao, detalhe == null ? "" : detalhe.substring(0, Math.min(300, detalhe.length())));
    }

    @Override
    public List<Auditoria> auditoria(String owner, Long clusterId, int limite) {
        String sql = "SELECT id, quem, origem, acao, detalhe, em, cluster_nome FROM k8s_auditoria WHERE owner = ?"
                + (clusterId == null ? "" : " AND cluster_id = ?") + " ORDER BY em DESC, id DESC LIMIT " + Math.max(1, Math.min(limite, 200));
        RowMapper<Auditoria> m = (rs, i) -> new Auditoria(rs.getLong("id"), rs.getString("quem"), rs.getString("origem"),
                rs.getString("acao"), rs.getString("detalhe"), rs.getTimestamp("em").toInstant(), rs.getString("cluster_nome"));
        return clusterId == null ? jdbc.query(sql, m, owner) : jdbc.query(sql, m, owner, clusterId);
    }
}
