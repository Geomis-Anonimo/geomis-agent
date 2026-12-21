package com.geomis.k8s;

import java.util.*;
import java.util.function.Function;

/**
 * Ligações com clique entre recursos (REGRAS.md 24), calculadas só com as fotos que a Ponte empurrou (sem perguntar ao cluster):
 * Service → pods (selector), Ingress → Services, PVC → pods que usam, pod → dono e PVCs, Secret/ConfigMap → "Usado por".
 */
public final class Ligacoes {
    public record Alvo(String tipo, String namespace, String nome) {}

    public record Grupo(String rotulo, List<Alvo> itens) {}

    static final int MAX = 50;
    private static final Set<String> USAM = Set.of("pods", "deployments", "statefulsets", "daemonsets", "jobs", "cronjobs");

    private Ligacoes() {}

    static Set<String> csv(Object o) {
        Set<String> s = new LinkedHashSet<>();
        if (o instanceof String t) for (String p : t.split(",")) if (!p.isBlank()) s.add(p.trim());
        return s;
    }

    private static List<Map<String, Object>> itens(Function<String, Optional<PonteHub.Foto>> fotos, String tipo) {
        return fotos.apply(tipo).map(PonteHub.Foto::itens).orElse(List.of());
    }

    private static boolean mesmoNs(Map<String, Object> m, String ns) {
        return Objects.equals(String.valueOf(m.getOrDefault("namespace", "")), ns == null ? "" : ns);
    }

    private static Optional<Map<String, Object>> achar(List<Map<String, Object>> l, String ns, String nome) {
        return l.stream().filter(m -> mesmoNs(m, ns) && nome.equals(String.valueOf(m.get("nome")))).findFirst();
    }

    private static Alvo alvo(String tipo, Map<String, Object> m) {
        return new Alvo(tipo, String.valueOf(m.getOrDefault("namespace", "")), String.valueOf(m.get("nome")));
    }

    /** "Deployment/api" → tipo da tela; desconhecido → null. */
    static String tipoDoDono(String kind) {
        return switch (kind) {
            case "Deployment" -> "deployments";
            case "StatefulSet" -> "statefulsets";
            case "DaemonSet" -> "daemonsets";
            case "Job" -> "jobs";
            case "CronJob" -> "cronjobs";
            default -> null;
        };
    }

    public static List<Grupo> calcular(Function<String, Optional<PonteHub.Foto>> fotos, String tipo, String ns, String nome) {
        List<Grupo> out = new ArrayList<>();
        switch (tipo) {
            case "services" -> achar(itens(fotos, "services"), ns, nome).ifPresent(svc -> {
                Set<String> sel = csv(svc.get("selector"));
                List<Alvo> pods = new ArrayList<>();
                if (!sel.isEmpty()) for (Map<String, Object> p : itens(fotos, "pods"))
                    if (mesmoNs(p, ns) && csv(p.get("labels")).containsAll(sel) && pods.size() < MAX) pods.add(alvo("pods", p));
                out.add(new Grupo("Pods (pelo selector)", pods));
            });
            case "ingresses" -> achar(itens(fotos, "ingresses"), ns, nome).ifPresent(ing -> {
                List<Alvo> svcs = new ArrayList<>();
                for (String s : csv(ing.get("servicos"))) if (svcs.size() < MAX) svcs.add(new Alvo("services", ns, s));
                out.add(new Grupo("Services", svcs));
            });
            case "pvcs" -> {
                List<Alvo> pods = new ArrayList<>();
                for (Map<String, Object> p : itens(fotos, "pods"))
                    if (mesmoNs(p, ns) && csv(p.get("pvcs")).contains(nome) && pods.size() < MAX) pods.add(alvo("pods", p));
                out.add(new Grupo("Pods que usam", pods));
            }
            case "pods" -> achar(itens(fotos, "pods"), ns, nome).ifPresent(p -> {
                List<Alvo> dono = new ArrayList<>();
                if (p.get("dono") instanceof String d && d.contains("/")) {
                    String t = tipoDoDono(d.substring(0, d.indexOf('/')));
                    if (t != null) dono.add(new Alvo(t, ns, d.substring(d.indexOf('/') + 1)));
                }
                if (!dono.isEmpty()) out.add(new Grupo("Dono", dono));
                List<Alvo> pvcs = new ArrayList<>();
                for (String c : csv(p.get("pvcs"))) pvcs.add(new Alvo("pvcs", ns, c));
                if (!pvcs.isEmpty()) out.add(new Grupo("PVCs", pvcs));
            });
            case "secrets", "configmaps" -> {
                String campo = tipo.equals("secrets") ? "usaSecrets" : "usaConfigMaps";
                for (String t : List.of("deployments", "statefulsets", "daemonsets", "cronjobs", "jobs", "pods")) {
                    if (!USAM.contains(t)) continue;
                    List<Alvo> l = new ArrayList<>();
                    for (Map<String, Object> m : itens(fotos, t))
                        if (mesmoNs(m, ns) && csv(m.get(campo)).contains(nome) && l.size() < MAX) l.add(alvo(t, m));
                    if (!l.isEmpty()) out.add(new Grupo("Usado por · " + t, l));
                }
            }
            default -> { }
        }
        return out;
    }
}
