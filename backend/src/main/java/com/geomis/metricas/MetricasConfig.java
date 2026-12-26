package com.geomis.metricas;

import com.geomis.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Parâmetros do módulo (REGRAS.md 22.10). Valor gravado vale; sem gravação, vale o padrão. Só o admin altera. */
@Service
public class MetricasConfig {
    /** chave → {padrão, mínimo, máximo}. */
    static final Map<String, double[]> NUMERICAS = new LinkedHashMap<>();
    static {
        NUMERICAS.put("sigmas", new double[]{3, 1, 10});
        NUMERICAS.put("minutos", new double[]{3, 1, 120});
        NUMERICAS.put("dias_minimos", new double[]{7, 1, 60});
        NUMERICAS.put("semanas", new double[]{4, 1, 26});
        NUMERICAS.put("amostras_minimas", new double[]{3, 1, 26});
        NUMERICAS.put("ret_bruto_dias", new double[]{7, 1, 90});
        NUMERICAS.put("ret_min_dias", new double[]{30, 1, 180});
        NUMERICAS.put("ret_hora_dias", new double[]{180, 60, 180});
        NUMERICAS.put("intervalo_aviso_min", new double[]{30, 1, 1440});
        NUMERICAS.put("fechamento_minutos", new double[]{5, 1, 120});
        NUMERICAS.put("resumo_avisos_horas", new double[]{6, 0, 168});
        NUMERICAS.put("parada_minutos", new double[]{3, 1, 120});
        NUMERICAS.put("parada_quase_zero", new double[]{0, 0, 1e6});
        NUMERICAS.put("parada_min_requisicoes", new double[]{0, 0, 1e6});
        NUMERICAS.put("parada_min_consultas", new double[]{0, 0, 1e6});
        NUMERICAS.put("parada_min_whatsapp", new double[]{0, 0, 1e6});
        NUMERICAS.put("estado_minutos", new double[]{3, 1, 120});
        NUMERICAS.put("parada_base_fraca_minutos", new double[]{10, 1, 240});
        NUMERICAS.put("comercial_inicio", new double[]{8, 0, 23});
        NUMERICAS.put("comercial_fim", new double[]{18, 1, 24});
        NUMERICAS.put("claude_limite_sessao", new double[]{0, 0, 1e12});
        NUMERICAS.put("claude_limite_semana", new double[]{0, 0, 1e12});
        NUMERICAS.put("claude_limite_opus", new double[]{0, 0, 1e12});
        NUMERICAS.put("claude_reset_dia", new double[]{1, 1, 7});
        NUMERICAS.put("claude_reset_hora", new double[]{0, 0, 23});
    }
    static final String ZONA = "claude_zona";
    static final String ZONA_PADRAO = "America/Sao_Paulo";

    private final JdbcTemplate jdbc;

    public MetricasConfig(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, String> todos() {
        Map<String, String> gravados = new LinkedHashMap<>();
        jdbc.query("SELECT chave, valor FROM metrica_config", rs -> { gravados.put(rs.getString(1), rs.getString(2)); });
        Map<String, String> out = new LinkedHashMap<>();
        NUMERICAS.forEach((k, v) -> out.put(k, gravados.getOrDefault(k, fmt(v[0]))));
        out.put(ZONA, gravados.getOrDefault(ZONA, ZONA_PADRAO));
        return out;
    }

    public double num(String chave) {
        String v = todos().get(chave);
        try {
            return Double.parseDouble(v);
        } catch (RuntimeException e) {
            return NUMERICAS.get(chave)[0];
        }
    }

    public ZoneId zona() {
        try {
            return ZoneId.of(todos().get(ZONA));
        } catch (RuntimeException e) {
            return ZoneId.of(ZONA_PADRAO);
        }
    }

    public void salvar(Map<String, String> novos) {
        for (Map.Entry<String, String> e : novos.entrySet()) {
            String k = e.getKey();
            String v = e.getValue() == null ? "" : e.getValue().strip();
            if (ZONA.equals(k)) {
                try {
                    ZoneId.of(v);
                } catch (RuntimeException ex) {
                    throw new BusinessException("Fuso horário inválido (ex.: America/Sao_Paulo).");
                }
            } else if (NUMERICAS.containsKey(k)) {
                double[] r = NUMERICAS.get(k);
                double n;
                try {
                    n = Double.parseDouble(v);
                } catch (NumberFormatException ex) {
                    throw new BusinessException("Valor inválido em " + k + ".");
                }
                if (n < r[1] || n > r[2]) throw new BusinessException("Valor fora do intervalo em " + k + " (" + fmt(r[1]) + " a " + fmt(r[2]) + ").");
                v = fmt(n);
            } else {
                throw new BusinessException("Parâmetro desconhecido: " + k + ".");
            }
            jdbc.update("INSERT INTO metrica_config (chave, valor) VALUES (?, ?) ON CONFLICT (chave) DO UPDATE SET valor = EXCLUDED.valor", k, v);
        }
    }

    static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    /** Chaves aceitas, para a tela. */
    public List<String> chaves() {
        return List.copyOf(todos().keySet());
    }
}
