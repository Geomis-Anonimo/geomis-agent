package com.geomis.noticias;

import com.geomis.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Ajustes do módulo (REGRAS.md 23.4): horário da busca, guarda em dias, liga/desliga e modo do aviso. Só o admin altera. */
@Service
public class NoticiasConfig {
    public static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    static final String HORA = "hora", RETENCAO = "retencao_dias", ATIVA = "ativa", MODO = "modo_aviso", ULTIMA = "ultima_busca";

    private final JdbcTemplate jdbc;

    public NoticiasConfig(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private Map<String, String> todos() {
        Map<String, String> m = new LinkedHashMap<>();
        jdbc.query("SELECT chave, valor FROM noticia_config", rs -> { m.put(rs.getString(1), rs.getString(2)); });
        return m;
    }

    public LocalTime hora() {
        try {
            return LocalTime.parse(todos().getOrDefault(HORA, "06:00"));
        } catch (DateTimeParseException e) {
            return LocalTime.of(6, 0);
        }
    }

    public int retencaoDias() {
        try {
            return Math.min(365, Math.max(1, Integer.parseInt(todos().getOrDefault(RETENCAO, "30"))));
        } catch (NumberFormatException e) {
            return 30;
        }
    }

    public boolean ativa() {
        return !"false".equals(todos().getOrDefault(ATIVA, "true"));
    }

    /** "busca" (padrão: uma mensagem por busca) ou "noticia". */
    public String modoAviso() {
        return "noticia".equals(todos().get(MODO)) ? "noticia" : "busca";
    }

    public Optional<Instant> ultimaBusca() {
        try {
            return Optional.ofNullable(todos().get(ULTIMA)).map(Instant::parse);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    public void registrarBusca(Instant quando) {
        gravar(ULTIMA, quando.toString());
    }

    public record Ajustes(String hora, Integer retencaoDias, Boolean ativa, String modoAviso) {}

    public void salvar(Ajustes a) {
        if (a.hora() != null) {
            try {
                gravar(HORA, LocalTime.parse(a.hora().trim()).withSecond(0).withNano(0).toString());
            } catch (DateTimeParseException e) {
                throw new BusinessException("Horário inválido. Use HH:mm, por exemplo 06:00.");
            }
        }
        if (a.retencaoDias() != null) {
            if (a.retencaoDias() < 1 || a.retencaoDias() > 365) throw new BusinessException("Guardar de 1 a 365 dias.");
            gravar(RETENCAO, String.valueOf(a.retencaoDias()));
        }
        if (a.ativa() != null) gravar(ATIVA, String.valueOf(a.ativa()));
        if (a.modoAviso() != null) {
            if (!a.modoAviso().equals("busca") && !a.modoAviso().equals("noticia")) throw new BusinessException("Modo de aviso inválido.");
            gravar(MODO, a.modoAviso());
        }
    }

    private void gravar(String chave, String valor) {
        jdbc.update("INSERT INTO noticia_config (chave, valor) VALUES (?,?) ON CONFLICT (chave) DO UPDATE SET valor = EXCLUDED.valor", chave, valor);
    }
}
