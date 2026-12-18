package com.geomis.metricas;

import com.geomis.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/** Tabela de preços por modelo (REGRAS.md 22.3). Todos leem; só o admin edita. Cache curto: o chat não espera o banco. */
@Service
public class PrecoService {
    private final JdbcTemplate jdbc;
    private volatile List<CustoIa.Preco> cache = List.of();
    private volatile Instant carregadoEm = Instant.EPOCH;

    public PrecoService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<CustoIa.Preco> lista() {
        if (carregadoEm.plusSeconds(60).isBefore(Instant.now())) {
            cache = jdbc.query("SELECT modelo, entrada_mi, saida_mi FROM metrica_preco ORDER BY modelo",
                    (rs, i) -> new CustoIa.Preco(rs.getString(1), rs.getDouble(2), rs.getDouble(3)));
            carregadoEm = Instant.now();
        }
        return cache;
    }

    public void salvar(String modelo, double entradaMi, double saidaMi) {
        String m = modelo == null ? "" : modelo.strip().toLowerCase();
        if (!m.matches("^[a-z0-9][a-z0-9._:/\\-]{0,119}$")) throw new BusinessException("Modelo inválido.");
        if (entradaMi < 0 || saidaMi < 0 || entradaMi > 100_000 || saidaMi > 100_000) throw new BusinessException("Preço fora do intervalo.");
        jdbc.update("INSERT INTO metrica_preco (modelo, entrada_mi, saida_mi) VALUES (?,?,?) "
                + "ON CONFLICT (modelo) DO UPDATE SET entrada_mi = EXCLUDED.entrada_mi, saida_mi = EXCLUDED.saida_mi", m, entradaMi, saidaMi);
        carregadoEm = Instant.EPOCH;
    }

    public void remover(String modelo) {
        jdbc.update("DELETE FROM metrica_preco WHERE modelo = ?", modelo == null ? "" : modelo.strip().toLowerCase());
        carregadoEm = Instant.EPOCH;
    }
}
