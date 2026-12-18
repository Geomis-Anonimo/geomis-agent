package com.geomis.metricas;

import com.geomis.metricas.UsoIaStore.LinhaHora;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.TreeSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Soma as linhas por hora no que a tela "Consumo de IA" mostra (REGRAS.md 22.4). Sem acesso a banco: só contas. */
public final class ConsumoIa {
    private ConsumoIa() {}

    public record PorProvedor(String provedor, String estado, long chamadas, long erros, long tokensIn, long tokensOut,
                              double custoUsd, boolean custoEq, boolean custoParcial) {}

    public record PorOrigem(String origem, long chamadas, long tokens) {}

    public record Hora(Instant hora, Map<String, Long> tokensPorProvedor) {}

    public record Resumo(long tokens, long tokensIn, long tokensOut, double custoUsd, boolean custoParcial, int provedoresAtivos,
                         long chamadas, long erros, List<PorProvedor> provedores, List<Hora> horas, List<PorOrigem> origens) {}

    /**
     * @param todos todos os provedores conhecidos (Chaves de IA): os sem chave e sem uso aparecem esmaecidos
     * @param comChave provedores com chave cadastrada por este usuário
     * @param provedorFiltro null = todos (só afeta o gráfico, as origens e os totais; a tabela mostra todos)
     */
    public static Resumo resumir(List<LinhaHora> linhas, Set<String> todos, Set<String> comChave, String provedorFiltro) {
        Set<String> provedores = new TreeSet<>(todos);
        linhas.forEach(l -> provedores.add(l.provedor())); // provedor novo aparece sozinho

        List<PorProvedor> tabela = new ArrayList<>();
        for (String p : provedores) {
            long ch = 0, er = 0, ti = 0, to = 0;
            double custo = 0;
            boolean eq = false, parcial = false;
            for (LinhaHora l : linhas) {
                if (!l.provedor().equals(p)) continue;
                ch += l.chamadas(); er += l.erros(); ti += l.tokensIn(); to += l.tokensOut(); custo += l.custoUsd();
                eq |= l.custoEq();
                parcial |= l.custoUsd() == 0 && l.tokensIn() + l.tokensOut() > 0;
            }
            String estado = ch > 0 ? "ativo" : comChave.contains(p) ? "ocioso" : "sem_chave";
            tabela.add(new PorProvedor(p, estado, ch, er, ti, to, custo, eq, parcial));
        }

        List<LinhaHora> filtradas = provedorFiltro == null ? linhas : linhas.stream().filter(l -> l.provedor().equals(provedorFiltro)).toList();
        long ti = 0, to = 0, ch = 0, er = 0;
        double custo = 0;
        boolean parcial = false;
        Map<Instant, Map<String, Long>> porHora = new TreeMap<>();
        Map<String, long[]> porOrigem = new LinkedHashMap<>();
        for (LinhaHora l : filtradas) {
            ti += l.tokensIn(); to += l.tokensOut(); ch += l.chamadas(); er += l.erros(); custo += l.custoUsd();
            parcial |= l.custoUsd() == 0 && l.tokensIn() + l.tokensOut() > 0;
            porHora.computeIfAbsent(l.hora(), k -> new LinkedHashMap<>()).merge(l.provedor(), l.tokensIn() + l.tokensOut(), Long::sum);
            long[] o = porOrigem.computeIfAbsent(l.origem(), k -> new long[2]);
            o[0] += l.chamadas();
            o[1] += l.tokensIn() + l.tokensOut();
        }
        List<Hora> horas = porHora.entrySet().stream().map(e -> new Hora(e.getKey(), e.getValue())).toList();
        List<PorOrigem> origens = porOrigem.entrySet().stream().map(e -> new PorOrigem(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.comparingLong(PorOrigem::tokens).reversed()).toList();
        int ativos = (int) tabela.stream().filter(t -> !"sem_chave".equals(t.estado())).count();
        return new Resumo(ti + to, ti, to, custo, parcial, ativos, ch, er, tabela, horas, origens);
    }
}
