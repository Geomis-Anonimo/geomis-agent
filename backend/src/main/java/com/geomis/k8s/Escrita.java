package com.geomis.k8s;

import java.util.List;
import java.util.Set;

/**
 * Permissões de escrita de um cluster (fase 3, REGRAS.md 24). Desligada por padrão. {@code acoes} são os botões liga/desliga:
 * reiniciar, escalar, rollback, pausar, deployment (imagem, env, resources), configmap e secret (este desligado por padrão).
 */
public record Escrita(boolean ligada, List<String> namespaces, List<String> acoes, int maxReplicas, int maxPorHora) {
    public static final List<String> GRUPOS = List.of("reiniciar", "escalar", "rollback", "pausar", "deployment", "configmap", "secret");
    public static final List<String> GRUPOS_PADRAO = GRUPOS.stream().filter(g -> !g.equals("secret")).toList();
    public static final int MAX_REPLICAS_PADRAO = 10;
    public static final int MAX_POR_HORA_PADRAO = 20;
    /** Nunca recebem escrita, mesmo que estejam na lista de leitura. */
    public static final Set<String> NAMESPACES_SEM_ESCRITA = Set.of("kube-system", "kube-public", "kube-node-lease", "geomis-ponte");
    public static final Escrita DESLIGADA = new Escrita(false, List.of(), GRUPOS_PADRAO, MAX_REPLICAS_PADRAO, MAX_POR_HORA_PADRAO);
}
