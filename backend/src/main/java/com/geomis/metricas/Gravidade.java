package com.geomis.metricas;

import java.util.List;
import java.util.Set;

/** Gravidade de uma anomalia (REGRAS.md 22.7): crítico avisa na hora; aviso entra no resumo. */
public final class Gravidade {
    private Gravidade() {}

    public static final String AVISO = "aviso";
    public static final String CRITICO = "critico";
    private static final Set<String> NOS_ESSENCIAIS = Set.of("banco", "api");
    static final List<String> ORDEM = List.of(AVISO, CRITICO);

    /**
     * Crítico: parada, limite fixo estourado ou distância de nível "erro" num nó essencial (Banco, Geomis API).
     *
     * @param base "faixa" ou "limite"
     * @param nivel distância estatística: info, atencao ou erro
     */
    public static String de(String no, String base, String nivel, boolean parada) {
        return parada || "limite".equals(base) || ("erro".equals(nivel) && NOS_ESSENCIAIS.contains(no)) ? CRITICO : AVISO;
    }

    static String maior(String a, String b) {
        return ORDEM.indexOf(a) >= ORDEM.indexOf(b) ? a : b;
    }
}
