package com.geomis.k8s;

import java.util.*;

/** Números do cluster calculados a partir das fotos que a Ponte empurrou (nós, pods por estado, alertas, eventos recentes). */
public final class VisaoGeral {
    public record Resumo(int nosProntos, int nosTotal, int pods, Map<String, Integer> podsPorEstado, int alertas,
                         List<Map<String, Object>> alertasLista, List<Map<String, Object>> eventosRecentes, int deployments,
                         int namespaces, boolean temDados) {}

    private VisaoGeral() {}

    public static Resumo calcular(Optional<PonteHub.Foto> nos, Optional<PonteHub.Foto> pods, Optional<PonteHub.Foto> deployments,
                                  Optional<PonteHub.Foto> eventos, Optional<PonteHub.Foto> namespaces) {
        List<Map<String, Object>> ns = nos.map(PonteHub.Foto::itens).orElse(List.of());
        List<Map<String, Object>> ps = pods.map(PonteHub.Foto::itens).orElse(List.of());
        int prontos = (int) ns.stream().filter(n -> "Pronto".equals(n.get("estado"))).count();
        Map<String, Integer> porEstado = new TreeMap<>();
        List<Map<String, Object>> alertas = new ArrayList<>();
        for (Map<String, Object> p : ps) {
            porEstado.merge(String.valueOf(p.getOrDefault("estado", "Desconhecido")), 1, Integer::sum);
            if (p.get("alerta") instanceof String a && !a.isBlank()) {
                if (alertas.size() < 50) alertas.add(Map.of("nome", String.valueOf(p.get("nome")), "namespace", String.valueOf(p.getOrDefault("namespace", "")),
                        "alerta", a, "reinicios", p.getOrDefault("reinicios", 0)));
            }
        }
        int totalAlertas = (int) ps.stream().filter(p -> p.get("alerta") instanceof String a && !a.isBlank()).count();
        List<Map<String, Object>> ev = new ArrayList<>(eventos.map(PonteHub.Foto::itens).orElse(List.of()));
        ev.sort(Comparator.comparing((Map<String, Object> e) -> String.valueOf(e.getOrDefault("ultima", ""))).reversed());
        List<Map<String, Object>> recentes = ev.size() > 10 ? new ArrayList<>(ev.subList(0, 10)) : ev;
        return new Resumo(prontos, ns.size(), ps.size(), porEstado, totalAlertas, alertas, recentes,
                deployments.map(f -> f.itens().size()).orElse(0), namespaces.map(f -> f.itens().size()).orElse(0),
                nos.isPresent() || pods.isPresent());
    }
}
