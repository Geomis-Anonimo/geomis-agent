package com.geomis.metricas;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/** Séries de infraestrutura (só admin): amostra bruta, agregado por minuto e por hora. */
@Repository
public class InfraStore {
    public record Ponto(Instant ts, double valor) {}

    private final JdbcTemplate jdbc;

    public InfraStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void gravar(String serie, Instant ts, double valor) {
        jdbc.update("INSERT INTO metrica_amostra (serie, ts, valor) VALUES (?,?,?)", serie, Timestamp.from(ts), valor);
        agregar(serie, "MIN", ts.truncatedTo(ChronoUnit.MINUTES), valor);
        agregar(serie, "HORA", ts.truncatedTo(ChronoUnit.HOURS), valor);
    }

    private void agregar(String serie, String nivel, Instant bucket, double v) {
        jdbc.update("INSERT INTO metrica_agregado (serie, nivel, bucket, n, soma, soma_quad, maximo) VALUES (?,?,?,1,?,?,?) "
                        + "ON CONFLICT (serie, nivel, bucket) DO UPDATE SET n = metrica_agregado.n + 1, "
                        + "soma = metrica_agregado.soma + EXCLUDED.soma, soma_quad = metrica_agregado.soma_quad + EXCLUDED.soma_quad, "
                        + "maximo = GREATEST(metrica_agregado.maximo, EXCLUDED.maximo)",
                serie, nivel, Timestamp.from(bucket), v, v * v, v);
    }

    /** Agregados por hora da série desde {@code desde}: é deles que sai a faixa normal ({@link Baseline}). */
    public List<Baseline.Hora> horas(String serie, Instant desde) {
        return jdbc.query("SELECT bucket, n, soma, soma_quad FROM metrica_agregado WHERE serie = ? AND nivel = 'HORA' AND bucket >= ?",
                (rs, i) -> new Baseline.Hora(rs.getTimestamp(1).toInstant(), rs.getLong(2), rs.getDouble(3), rs.getDouble(4)),
                serie, Timestamp.from(desde));
    }

    /** Primeira hora com dado da série (para saber quantos dias de histórico existem). */
    public Optional<Instant> primeiraHora(String serie) {
        Timestamp t = jdbc.queryForObject("SELECT min(bucket) FROM metrica_agregado WHERE serie = ? AND nivel = 'HORA'", Timestamp.class, serie);
        return Optional.ofNullable(t).map(Timestamp::toInstant);
    }

    /** A série passou de {@code acimaDe} em alguma hora desde {@code desde}? (série nunca usada não alarma parada) */
    public boolean teveMovimento(String serie, Instant desde, double acimaDe) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM metrica_agregado WHERE serie = ? AND nivel = 'HORA' AND bucket >= ? AND maximo > ?",
                Integer.class, serie, Timestamp.from(desde), acimaDe);
        return n != null && n > 0;
    }

    /** Pontos para o gráfico: por minuto (até 30 dias) ou por hora (até 1 ano). */
    public List<Ponto> pontos(String serie, Instant desde, boolean porHora) {
        return jdbc.query("SELECT bucket, soma / n FROM metrica_agregado WHERE serie = ? AND nivel = ? AND bucket >= ? ORDER BY bucket",
                (rs, i) -> new Ponto(rs.getTimestamp(1).toInstant(), rs.getDouble(2)), serie, porHora ? "HORA" : "MIN", Timestamp.from(desde));
    }

    public Optional<Ponto> ultimo(String serie, Instant desde) {
        List<Ponto> l = jdbc.query("SELECT ts, valor FROM metrica_amostra WHERE serie = ? AND ts >= ? ORDER BY ts DESC LIMIT 1",
                (rs, i) -> new Ponto(rs.getTimestamp(1).toInstant(), rs.getDouble(2)), serie, Timestamp.from(desde));
        return l.stream().findFirst();
    }

    /** Retenção: apaga bruto, minuto e hora anteriores aos cortes. */
    public int apagar(Retencao.Cortes c) {
        return jdbc.update("DELETE FROM metrica_amostra WHERE ts < ?", Timestamp.from(c.bruto()))
                + jdbc.update("DELETE FROM metrica_agregado WHERE nivel = 'MIN' AND bucket < ?", Timestamp.from(c.minuto()))
                + jdbc.update("DELETE FROM metrica_agregado WHERE nivel = 'HORA' AND bucket < ?", Timestamp.from(c.hora()));
    }
}
