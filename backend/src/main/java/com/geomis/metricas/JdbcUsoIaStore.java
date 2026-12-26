package com.geomis.metricas;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Repository
public class JdbcUsoIaStore implements UsoIaStore {
    private final JdbcTemplate jdbc;

    public JdbcUsoIaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void gravar(UsoIa u) {
        String modelo = u.modelo() == null ? "" : u.modelo();
        jdbc.update("INSERT INTO metrica_ia_uso (owner, provedor, modelo, origem, tokens_in, tokens_out, latencia_ms, status, custo_usd, custo_tipo, criado_em) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                u.owner(), u.provedor(), modelo, u.origem(), u.tokensIn(), u.tokensOut(), u.latenciaMs(), u.status(),
                u.custoUsd(), u.custoTipo(), Timestamp.from(u.quando()));
        Timestamp hora = Timestamp.from(u.quando().truncatedTo(ChronoUnit.HOURS));
        jdbc.update("INSERT INTO metrica_ia_hora (owner, provedor, modelo, origem, hora, chamadas, erros, tokens_in, tokens_out, custo_usd, custo_eq) "
                        + "VALUES (?,?,?,?,?,1,?,?,?,?,?) "
                        + "ON CONFLICT (owner, provedor, modelo, origem, hora) DO UPDATE SET "
                        + "chamadas = metrica_ia_hora.chamadas + 1, erros = metrica_ia_hora.erros + EXCLUDED.erros, "
                        + "tokens_in = metrica_ia_hora.tokens_in + EXCLUDED.tokens_in, tokens_out = metrica_ia_hora.tokens_out + EXCLUDED.tokens_out, "
                        + "custo_usd = metrica_ia_hora.custo_usd + EXCLUDED.custo_usd, custo_eq = metrica_ia_hora.custo_eq OR EXCLUDED.custo_eq",
                u.owner(), u.provedor(), modelo, u.origem(), hora, u.erro() ? 1 : 0, u.tokensIn(), u.tokensOut(),
                u.custoUsd() == null ? 0.0 : u.custoUsd(), "eq".equals(u.custoTipo()));
    }

    @Override
    public List<LinhaHora> horas(String owner, Instant desde, String provedor) {
        String sql = "SELECT provedor, modelo, origem, hora, chamadas, erros, tokens_in, tokens_out, custo_usd, custo_eq "
                + "FROM metrica_ia_hora WHERE owner = ? AND hora >= ?" + (provedor == null ? "" : " AND provedor = ?") + " ORDER BY hora";
        Object[] args = provedor == null ? new Object[]{owner, Timestamp.from(desde)} : new Object[]{owner, Timestamp.from(desde), provedor};
        return jdbc.query(sql, (rs, i) -> new LinhaHora(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getTimestamp(4).toInstant(), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                rs.getBigDecimal(9).doubleValue(), rs.getBoolean(10)), args);
    }

    @Override
    public List<LinhaHora> horasDeTodos(Instant desde, String provedor) {
        String sql = "SELECT provedor, modelo, origem, hora, sum(chamadas), sum(erros), sum(tokens_in), sum(tokens_out), sum(custo_usd), bool_or(custo_eq) "
                + "FROM metrica_ia_hora WHERE hora >= ?" + (provedor == null ? "" : " AND provedor = ?") + " GROUP BY provedor, modelo, origem, hora ORDER BY hora";
        Object[] args = provedor == null ? new Object[]{Timestamp.from(desde)} : new Object[]{Timestamp.from(desde), provedor};
        return jdbc.query(sql, (rs, i) -> new LinhaHora(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getTimestamp(4).toInstant(), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                rs.getBigDecimal(9).doubleValue(), rs.getBoolean(10)), args);
    }

    @Override
    public long chamadasDesde(String owner, Instant desde) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM metrica_ia_uso WHERE owner = ? AND criado_em >= ?", Long.class, owner, Timestamp.from(desde));
        return n == null ? 0 : n;
    }

    @Override
    public int apagar(Instant brutoAntes, Instant horaAntes) {
        return jdbc.update("DELETE FROM metrica_ia_uso WHERE criado_em < ?", Timestamp.from(brutoAntes))
                + jdbc.update("DELETE FROM metrica_ia_hora WHERE hora < ?", Timestamp.from(horaAntes));
    }
}
