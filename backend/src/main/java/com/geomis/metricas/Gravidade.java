package com.geomis.metricas;

import java.util.List;

/** Gravidade de uma anomalia (REGRAS.md 22.7): crítico avisa na hora; aviso entra no resumo. */
public final class Gravidade {
    private Gravidade() {}

    public static final String AVISO = "aviso";
    public static final String CRITICO = "critico";
    static final List<String> ORDEM = List.of(AVISO, CRITICO);

    /**
     * Crítico: parada, sonda de estado em erro ou limite fixo estourado. A distância estatística sozinha é sempre aviso.
     *
     * @param base "faixa", "limite" ou "estado"
     */
    public static String de(String base, boolean parada) {
        return parada || "limite".equals(base) || "estado".equals(base) ? CRITICO : AVISO;
    }

    static String maior(String a, String b) {
        return ORDEM.indexOf(a) >= ORDEM.indexOf(b) ? a : b;
    }
}
