package com.geomis.limpeza;

import com.geomis.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** Ajustes da limpeza (só admin). Sem gravação, vale o padrão: dry-run ligado, 03:30, conversas nunca por idade. */
@Component
public class LimpezaConfig {
    static final String DRY_RUN = "dry_run";
    static final String HORA = "hora";
    static final String ARQUIVADAS = "arquivadas_dias";
    static final String ATIVAS = "ativas_dias";

    private record Faixa(int padrao, int min, int max, boolean nunca) {
        boolean aceita(int n) {
            return (nunca && n == 0) || (n >= min && n <= max);
        }
    }

    private static final Map<String, Faixa> NUMERICAS = new LinkedHashMap<>();
    static {
        for (Catalogo.Regra r : Catalogo.REGRAS) {
            if (r.chaveDias() == null) continue;
            NUMERICAS.put(r.chaveDias(), r.grupo() == Catalogo.Grupo.LOG
                    ? new Faixa(r.padrao(), Catalogo.LOG_MIN, Catalogo.LOG_MAX, r.permiteNunca())
                    : new Faixa(r.padrao(), Catalogo.METRICA_MIN, Catalogo.METRICA_MAX, false));
        }
        NUMERICAS.put(ARQUIVADAS, new Faixa(0, 0, 3650, false)); // 0 = desligada
        NUMERICAS.put(ATIVAS, new Faixa(0, 0, 3650, false));
    }

    private final JdbcTemplate jdbc;

    public LimpezaConfig(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, String> todos() {
        Map<String, String> gravados = new LinkedHashMap<>();
        jdbc.query("SELECT chave, valor FROM limpeza_config", rs -> { gravados.put(rs.getString(1), rs.getString(2)); });
        Map<String, String> out = new LinkedHashMap<>();
        out.put(DRY_RUN, gravados.getOrDefault(DRY_RUN, "true"));
        out.put(HORA, gravados.getOrDefault(HORA, "03:30"));
        NUMERICAS.forEach((k, f) -> out.put(k, gravados.getOrDefault(k, String.valueOf(f.padrao()))));
        return out;
    }

    /** Qualquer coisa que não seja "false" é simulação: na dúvida, não apaga. */
    public boolean simulacao() {
        return !"false".equals(todos().get(DRY_RUN));
    }

    public LocalTime hora() {
        return LocalTime.parse(todos().get(HORA));
    }

    /** Dias guardados, sempre dentro da faixa permitida (0 = nunca, onde aceito). */
    public int dias(String chave) {
        Faixa f = NUMERICAS.get(chave);
        try {
            int n = Integer.parseInt(todos().get(chave));
            return f.aceita(n) ? n : Math.min(f.max(), Math.max(f.min(), n));
        } catch (NumberFormatException e) {
            return f.padrao();
        }
    }

    /** Valida tudo antes de gravar qualquer coisa. */
    public void salvar(Map<String, String> novos) {
        Map<String, String> ok = new LinkedHashMap<>();
        novos.forEach((k, bruto) -> {
            String v = bruto == null ? "" : bruto.strip();
            if (DRY_RUN.equals(k)) {
                if (!v.equals("true") && !v.equals("false")) throw new BusinessException("Valor inválido em simulação.");
            } else if (HORA.equals(k)) {
                if (!v.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new BusinessException("Horário inválido (ex.: 03:30).");
            } else if (NUMERICAS.containsKey(k)) {
                Faixa f = NUMERICAS.get(k);
                int n;
                try {
                    n = Integer.parseInt(v);
                } catch (NumberFormatException e) {
                    throw new BusinessException("Valor inválido em " + k + " (use dias inteiros).");
                }
                if (!f.aceita(n)) {
                    throw new BusinessException("Valor fora do intervalo em " + k + " (" + f.min() + " a " + f.max()
                            + (f.nunca() ? ", ou 0 para nunca apagar" : "") + ").");
                }
                v = String.valueOf(n);
            } else {
                throw new BusinessException("Parâmetro desconhecido.");
            }
            ok.put(k, v);
        });
        ok.forEach((k, v) -> jdbc.update("INSERT INTO limpeza_config (chave, valor) VALUES (?, ?) "
                + "ON CONFLICT (chave) DO UPDATE SET valor = EXCLUDED.valor", k, v));
    }
}
