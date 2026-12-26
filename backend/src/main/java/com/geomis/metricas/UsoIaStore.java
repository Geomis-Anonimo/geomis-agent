package com.geomis.metricas;

import java.time.Instant;
import java.util.List;

/** Onde o uso de IA fica guardado. Toda leitura leva o dono, fora a soma de todos (só admin), que não diz de quem é cada número. */
public interface UsoIaStore {

    /** Uma linha agregada por hora (a mesma granularidade dos gráficos). */
    record LinhaHora(String provedor, String modelo, String origem, Instant hora, long chamadas, long erros,
                     long tokensIn, long tokensOut, double custoUsd, boolean custoEq) {}

    /** Grava a chamada (bruta, 7 dias) e soma no agregado da hora (1 ano). */
    void gravar(UsoIa uso);

    /** provedor null = todos. Só as linhas do dono. */
    List<LinhaHora> horas(String owner, Instant desde, String provedor);

    /** A soma de todos os donos por hora, sem o dono. Só para o admin. */
    List<LinhaHora> horasDeTodos(Instant desde, String provedor);

    /** Todas as chamadas do dono desde o instante (para latência e erros recentes). */
    long chamadasDesde(String owner, Instant desde);

    /** Retenção: apaga o bruto anterior a bruto e o agregado anterior a hora. Devolve quantas linhas saíram. */
    int apagar(Instant brutoAntes, Instant horaAntes);
}
