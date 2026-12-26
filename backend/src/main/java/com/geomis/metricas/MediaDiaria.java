package com.geomis.metricas;

import com.geomis.metricas.UsoIaStore.LinhaHora;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Consumo médio por dia (REGRAS.md 22.4). Média = dias completos antes de hoje, contando os dias sem uso como zero;
 * quem começou há menos tempo que a janela é dividido só pelos dias desde o primeiro uso. Sem acesso a banco: só contas.
 */
public final class MediaDiaria {
    private MediaDiaria() {}

    public record Valor(double tokens, double custoUsd) {}

    /** {@code vezes7} = hoje ÷ média de 7 dias; null se não há média. */
    public record Linha(String nome, Valor hoje, Valor media7, Valor media30, Double vezes7) {}

    /** @param projecaoMes gasto do mês até ontem + hoje + média de 7 dias nos dias que faltam; null sem histórico */
    public record Resumo(int dias7, int dias30, Linha total, Valor mes, Valor projecaoMes, boolean custoParcial,
                         List<Linha> provedores, List<Linha> modelos, List<Linha> origens) {}

    public static Resumo calcular(List<LinhaHora> linhas, Instant agora, ZoneId zona) {
        LocalDate hoje = agora.atZone(zona).toLocalDate();
        LocalDate primeiro = linhas.stream().map(l -> dia(l, zona)).min(Comparator.naturalOrder()).orElse(hoje);
        int historico = (int) Math.max(0, ChronoUnit.DAYS.between(primeiro, hoje));
        int d7 = Math.min(7, historico), d30 = Math.min(30, historico);

        Linha total = linha("Total", linhas, hoje, zona, d7, d30);
        LocalDate inicioMes = hoje.withDayOfMonth(1);
        Valor mes = soma(linhas.stream().filter(l -> !dia(l, zona).isBefore(inicioMes)).toList());
        Valor projecao = null;
        if (d7 > 0) {
            // hoje ainda não acabou: vale o maior entre o que já saiu e a média
            int restantes = hoje.lengthOfMonth() - hoje.getDayOfMonth();
            Valor h = total.hoje(), m = total.media7();
            projecao = new Valor(mes.tokens() - h.tokens() + Math.max(h.tokens(), m.tokens()) + m.tokens() * restantes,
                    mes.custoUsd() - h.custoUsd() + Math.max(h.custoUsd(), m.custoUsd()) + m.custoUsd() * restantes);
        }
        boolean parcial = linhas.stream().anyMatch(l -> l.custoUsd() == 0 && l.tokensIn() + l.tokensOut() > 0);
        return new Resumo(d7, d30, total, mes, projecao, parcial,
                por(linhas, LinhaHora::provedor, hoje, zona, d7, d30),
                por(linhas, l -> l.modelo().isBlank() ? "(sem modelo)" : l.modelo(), hoje, zona, d7, d30),
                por(linhas, LinhaHora::origem, hoje, zona, d7, d30));
    }

    private static LocalDate dia(LinhaHora l, ZoneId zona) {
        return l.hora().atZone(zona).toLocalDate();
    }

    private static Valor soma(List<LinhaHora> linhas) {
        double t = 0, c = 0;
        for (LinhaHora l : linhas) {
            t += l.tokensIn() + l.tokensOut();
            c += l.custoUsd();
        }
        return new Valor(t, c);
    }

    private static Valor media(List<LinhaHora> linhas, LocalDate hoje, ZoneId zona, int dias) {
        if (dias == 0) return new Valor(0, 0);
        LocalDate desde = hoje.minusDays(dias);
        Valor s = soma(linhas.stream().filter(l -> !dia(l, zona).isBefore(desde) && dia(l, zona).isBefore(hoje)).toList());
        return new Valor(s.tokens() / dias, s.custoUsd() / dias);
    }

    private static Linha linha(String nome, List<LinhaHora> linhas, LocalDate hoje, ZoneId zona, int d7, int d30) {
        Valor h = soma(linhas.stream().filter(l -> dia(l, zona).equals(hoje)).toList());
        Valor m7 = media(linhas, hoje, zona, d7);
        return new Linha(nome, h, m7, media(linhas, hoje, zona, d30), m7.tokens() > 0 ? h.tokens() / m7.tokens() : null);
    }

    /** Só entra quem usou hoje ou nos últimos 30 dias. Maior média primeiro. */
    private static List<Linha> por(List<LinhaHora> linhas, Function<LinhaHora, String> chave, LocalDate hoje, ZoneId zona, int d7, int d30) {
        List<Linha> out = new ArrayList<>();
        linhas.stream().map(chave).distinct().forEach(k -> {
            Linha l = linha(k, linhas.stream().filter(x -> chave.apply(x).equals(k)).toList(), hoje, zona, d7, d30);
            if (l.hoje().tokens() > 0 || l.media30().tokens() > 0) out.add(l);
        });
        out.sort(Comparator.<Linha>comparingDouble(l -> l.media30().tokens()).thenComparingDouble(l -> l.hoje().tokens()).reversed());
        return out;
    }
}
