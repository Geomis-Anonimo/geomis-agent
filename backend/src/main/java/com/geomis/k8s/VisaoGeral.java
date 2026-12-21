package com.geomis.k8s;

import java.util.*;
import java.util.function.Function;

/** Números do cluster calculados a partir das fotos que a Ponte empurrou (nós, pods por estado, alertas, eventos recentes). */
public final class VisaoGeral {
    public record Resumo(int nosProntos, int nosTotal, int pods, Map<String, Integer> podsPorEstado, int alertas,
                         List<Map<String, Object>> alertasLista, List<Map<String, Object>> eventosRecentes, int deployments,
                         int namespaces, boolean temDados) {}

    /** Tipos além dos pods que geram alerta na visão geral (Job falhado, CronJob suspenso, PVC pendente, StatefulSet/DaemonSet incompleto, Ingress sem backend). */
    static final List<String> TIPOS_COM_ALERTA = List.of("jobs", "cronjobs", "pvcs", "statefulsets", "daemonsets", "ingresses");
    static final int MAX_ALERTAS_LISTA = 50;

    private VisaoGeral() {}

    private static List<Map<String, Object>> itens(Function<String, Optional<PonteHub.Foto>> fotos, String tipo) {
        return fotos.apply(tipo).map(PonteHub.Foto::itens).orElse(List.of());
    }

    private static boolean comAlerta(Map<String, Object> m) {
        return m.get("alerta") instanceof String a && !a.isBlank();
    }

    public static Resumo calcular(Function<String, Optional<PonteHub.Foto>> fotos) {
        List<Map<String, Object>> ns = itens(fotos, "nodes");
        List<Map<String, Object>> ps = itens(fotos, "pods");
        int prontos = (int) ns.stream().filter(n -> "Pronto".equals(n.get("estado"))).count();
        Map<String, Integer> porEstado = new TreeMap<>();
        List<Map<String, Object>> alertas = new ArrayList<>();
        int totalAlertas = 0;
        for (Map<String, Object> p : ps) {
            porEstado.merge(String.valueOf(p.getOrDefault("estado", "Desconhecido")), 1, Integer::sum);
            if (comAlerta(p)) {
                totalAlertas++;
                if (alertas.size() < MAX_ALERTAS_LISTA) alertas.add(Map.of("tipo", "pods", "nome", String.valueOf(p.get("nome")), "namespace", String.valueOf(p.getOrDefault("namespace", "")),
                        "alerta", String.valueOf(p.get("alerta")), "reinicios", p.getOrDefault("reinicios", 0)));
            }
        }
        for (String tipo : TIPOS_COM_ALERTA) {
            for (Map<String, Object> m : itens(fotos, tipo)) {
                if (!comAlerta(m)) continue;
                totalAlertas++;
                if (alertas.size() < MAX_ALERTAS_LISTA) alertas.add(Map.of("tipo", tipo, "nome", String.valueOf(m.get("nome")), "namespace", String.valueOf(m.getOrDefault("namespace", "")),
                        "alerta", String.valueOf(m.get("alerta")), "reinicios", 0));
            }
        }
        List<Map<String, Object>> ev = new ArrayList<>(itens(fotos, "events"));
        ev.sort(Comparator.comparing((Map<String, Object> e) -> String.valueOf(e.getOrDefault("ultima", ""))).reversed());
        List<Map<String, Object>> recentes = ev.size() > 10 ? new ArrayList<>(ev.subList(0, 10)) : ev;
        return new Resumo(prontos, ns.size(), ps.size(), porEstado, totalAlertas, alertas, recentes,
                itens(fotos, "deployments").size(), itens(fotos, "namespaces").size(),
                fotos.apply("nodes").isPresent() || fotos.apply("pods").isPresent());
    }
}
