package com.geomis.metricas;

import com.geomis.metricas.AnomaliaService.Anomalia;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agrupa anomalias em cascata, Banco → API → Cliente (REGRAS.md 22.7): a que começou perto de outra mais funda é efeito dela
 * ({@code raizId}). Disco e tamanho do banco crescem devagar e não entram.
 */
public final class Cascata {
    private Cascata() {}

    static final Duration JANELA = Duration.ofMinutes(10);
    static final int FORA = 99;
    private static final Map<String, Integer> NIVEIS = Map.of("banco", 0, "api", 1, "cliente", 2);
    private static final Set<String> IGNORADAS = Set.of("servidor.disco", "db.tamanho_mb");
    private static final List<String> SEVERIDADES = List.of("info", "atencao", "erro");

    static int nivel(Series.Serie s) {
        return IGNORADAS.contains(s.id()) ? FORA : NIVEIS.getOrDefault(s.no(), FORA);
    }

    private static int nivel(Anomalia a) {
        return IGNORADAS.contains(a.serie()) ? FORA : NIVEIS.getOrDefault(a.no(), FORA);
    }

    /** Preenche {@code raizId} dos efeitos com a origem mais funda (no empate, a mais antiga). Mantém a ordem da lista. */
    public static List<Anomalia> agrupar(List<Anomalia> lista) {
        return lista.stream().map(a -> {
            int n = nivel(a);
            if (n == FORA) return a;
            return lista.stream()
                    .filter(o -> nivel(o) < n && Duration.between(o.inicio(), a.inicio()).abs().compareTo(JANELA) <= 0)
                    .min(Comparator.<Anomalia>comparingInt(Cascata::nivel).thenComparing(Anomalia::inicio))
                    .map(o -> a.comRaiz(o.id()))
                    .orElse(a);
        }).toList();
    }

    /** O efeito não avisa em separado, a não ser que seja mais grave que a origem. */
    static boolean cobertaPelaOrigem(long id, List<Anomalia> ativas) {
        Anomalia a = ativas.stream().filter(x -> x.id() == id).findFirst().orElse(null);
        if (a == null || a.raizId() == null) return false;
        return ativas.stream().anyMatch(o -> o.id() == a.raizId() && "aberta".equals(o.estado())
                && SEVERIDADES.indexOf(o.severidade()) >= SEVERIDADES.indexOf(a.severidade()));
    }

    /** Quantos problemas há em aberto: cada cascata conta uma vez. */
    public static long problemasAbertos(List<Anomalia> ativas) {
        return ativas.stream().filter(a -> "aberta".equals(a.estado()))
                .map(a -> a.raizId() == null ? a.id() : a.raizId()).distinct().count();
    }
}
