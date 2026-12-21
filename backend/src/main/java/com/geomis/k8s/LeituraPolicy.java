package com.geomis.k8s;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Regras de leitura da fase 1 (REGRAS.md 24): lista fixa de tipos, namespaces de sistema fora por padrão,
 * só os verbos get, list e watch. Secrets não existem. A Ponte repete as mesmas regras do lado dela.
 */
public final class LeituraPolicy {
    /** Tipos da fase 1. A ordem é a do menu. */
    public static final List<String> TIPOS = List.of("nodes", "pods", "deployments", "events", "namespaces");
    public static final Set<String> VERBOS = Set.of("get", "list", "watch");
    public static final Set<String> NAMESPACES_SISTEMA = Set.of("kube-system", "kube-public", "kube-node-lease");
    /** Tipos sem namespace. */
    public static final Set<String> SEM_NAMESPACE = Set.of("nodes", "namespaces");
    private static final Pattern NOME = Pattern.compile("[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?");

    private LeituraPolicy() {}

    public static boolean nomeValido(String s) {
        return s != null && NOME.matcher(s).matches();
    }

    public static boolean verboPermitido(String verbo) {
        return verbo != null && VERBOS.contains(verbo);
    }

    /** Lista separada por vírgula → itens limpos e únicos. */
    public static List<String> lista(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)).stream().toList();
    }

    public static boolean tipoPermitido(List<String> tiposDoCluster, String tipo) {
        return tipo != null && TIPOS.contains(tipo) && tiposDoCluster.contains(tipo);
    }

    /**
     * Namespace permitido? Lista vazia = todos, menos os de sistema. Lista preenchida = só os dela
     * (e aí kube-system só entra se o dono o escreveu). Tipos sem namespace (nodes, namespaces) sempre passam aqui.
     */
    public static boolean namespacePermitido(List<String> permitidos, String ns) {
        if (ns == null || ns.isEmpty()) return true;
        if (permitidos.isEmpty()) return !NAMESPACES_SISTEMA.contains(ns);
        return permitidos.contains(ns);
    }
}
