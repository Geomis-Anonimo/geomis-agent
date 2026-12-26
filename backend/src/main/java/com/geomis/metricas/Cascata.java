package com.geomis.metricas;

import com.geomis.metricas.AnomaliaService.Anomalia;

import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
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

    static int nivel(Series.Serie s) {
        return IGNORADAS.contains(s.id()) ? FORA : NIVEIS.getOrDefault(s.no(), FORA);
    }

    private static int nivel(Anomalia a) {
        return IGNORADAS.contains(a.serie()) ? FORA : NIVEIS.getOrDefault(a.no(), FORA);
    }

    /**
     * Preenche {@code raizId} dos efeitos com a origem mais funda (no empate, a mais antiga) e a gravidade do incidente,
     * que é a do item mais grave do grupo. Mantém a ordem da lista.
     */
    public static List<Anomalia> agrupar(List<Anomalia> lista) {
        List<Anomalia> comRaiz = lista.stream().map(a -> {
            int n = nivel(a);
            if (n == FORA) return a;
            return lista.stream()
                    .filter(o -> nivel(o) < n && Duration.between(o.inicio(), a.inicio()).abs().compareTo(JANELA) <= 0)
                    .min(Comparator.<Anomalia>comparingInt(Cascata::nivel).thenComparing(Anomalia::inicio))
                    .map(o -> a.noIncidente(o.id(), a.severidade()))
                    .orElse(a);
        }).toList();
        Map<Long, String> gravidade = new HashMap<>();
        comRaiz.forEach(a -> gravidade.merge(incidente(a), a.severidade(), Gravidade::maior));
        return comRaiz.stream().map(a -> a.noIncidente(a.raizId(), gravidade.get(incidente(a)))).toList();
    }

    private static long incidente(Anomalia a) {
        return a.raizId() == null ? a.id() : a.raizId();
    }

    /**
     * O incidente avisa uma vez: um item não avisa se outro em aberto, tão grave quanto ele, é a origem ou já avisou.
     *
     * @param jaAvisadas ids que já tiveram aviso na hora
     */
    static boolean cobertaPeloIncidente(long id, List<Anomalia> ativas, Set<Long> jaAvisadas) {
        Anomalia a = ativas.stream().filter(x -> x.id() == id).findFirst().orElse(null);
        if (a == null) return false;
        return ativas.stream().anyMatch(o -> o.id() != id && incidente(o) == incidente(a) && "aberta".equals(o.estado())
                && Gravidade.maior(o.severidade(), a.severidade()).equals(o.severidade())
                && (jaAvisadas.contains(o.id()) || (a.raizId() != null && o.id() == a.raizId())));
    }

    /** Quantos problemas há em aberto: cada cascata conta uma vez. */
    public static long problemasAbertos(List<Anomalia> ativas) {
        return ativas.stream().filter(a -> "aberta".equals(a.estado())).map(Cascata::incidente).distinct().count();
    }

    /** O mesmo, só dos incidentes desta gravidade. */
    public static long problemasAbertos(List<Anomalia> ativas, String gravidade) {
        return ativas.stream().filter(a -> "aberta".equals(a.estado()) && gravidade.equals(a.gravidadeIncidente()))
                .map(Cascata::incidente).distinct().count();
    }
}
