package com.geomis.k8s;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LeituraPolicyTest {
    @Test
    void soVerbosDeLeitura() {
        for (String v : List.of("get", "list", "watch")) assertTrue(LeituraPolicy.verboPermitido(v));
        for (String v : List.of("delete", "create", "update", "patch", "apply", "exec", "deletecollection", "", "GET")) assertFalse(LeituraPolicy.verboPermitido(v), v);
        assertFalse(LeituraPolicy.verboPermitido(null));
    }

    @Test
    void soTiposDaListaFixaESecretsFicamDesligadosPorPadrao() {
        List<String> todos = LeituraPolicy.TIPOS;
        assertEquals(16, todos.size());
        assertTrue(todos.containsAll(List.of("statefulsets", "daemonsets", "jobs", "cronjobs", "configmaps", "secrets", "services", "ingresses", "pvcs", "pvs", "storageclasses")));
        assertFalse(LeituraPolicy.TIPOS_PADRAO.contains("secrets"), "Secrets nascem desligados");
        for (String t : List.of("pods/exec", "serviceaccounts", "roles", "../secrets", "secrets/valor"))
            assertFalse(LeituraPolicy.tipoPermitido(todos, t), t);
        assertFalse(LeituraPolicy.tipoPermitido(List.of("pods"), "nodes"));
    }

    @Test
    void namespacesDeSistemaFicamForaPorPadrao() {
        assertFalse(LeituraPolicy.namespacePermitido(List.of(), "kube-system"));
        assertTrue(LeituraPolicy.namespacePermitido(List.of(), "prod"));
        assertTrue(LeituraPolicy.namespacePermitido(List.of("prod"), "prod"));
        assertFalse(LeituraPolicy.namespacePermitido(List.of("prod"), "hml"));
        assertFalse(LeituraPolicy.namespacePermitido(List.of("prod"), "kube-system"));
        assertTrue(LeituraPolicy.namespacePermitido(List.of("prod", "kube-system"), "kube-system"));
    }

    @Test
    void nomesSegueOPadraoDoKubernetes() {
        assertTrue(LeituraPolicy.nomeValido("worker-fila-7d9c6b8f5-x2kqp"));
        assertTrue(LeituraPolicy.nomeValido("ip-10-0-0-1.ec2.internal"));
        for (String ruim : List.of("../etc", "a/b", "A", "x y", "", "-a", "a;b"))
            assertFalse(LeituraPolicy.nomeValido(ruim), ruim);
    }
}
