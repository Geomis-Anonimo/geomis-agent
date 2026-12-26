package com.geomis.metricas;

import com.geomis.agent.CredencialService;
import com.geomis.common.BusinessException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.stream.Collectors;

/** Consumo de IA do dono (REGRAS.md 22.4). O dono é sempre quem está logado: nunca vem da requisição. */
@Service
public class MetricasIaService {
    private final UsoIaStore store;
    private final MetricasConfig config;
    private final CredencialService credenciais;

    public MetricasIaService(UsoIaStore store, MetricasConfig config, CredencialService credenciais) {
        this.store = store;
        this.config = config;
        this.credenciais = credenciais;
    }

    public ConsumoIa.Resumo resumo(String owner, String periodo, String provedor) {
        return resumo(owner, periodo, provedor, Instant.now(), config.zona(),
                credenciais.minhas().stream().map(CredencialService.CredencialDto::provedor).collect(Collectors.toSet()));
    }

    public MediaDiaria.Resumo media(String owner, String provedor) {
        return media(owner, provedor, Instant.now(), config.zona());
    }

    MediaDiaria.Resumo media(String owner, String provedor, Instant agora, ZoneId zona) {
        String filtro = filtro(provedor);
        // 60 dias: cobre a média de 30, o mês corrente e diz se há histórico anterior à janela
        Instant desde = agora.atZone(zona).toLocalDate().minusDays(60).atStartOfDay(zona).toInstant();
        return MediaDiaria.calcular(store.horas(owner, desde, filtro), agora, zona);
    }

    private static String filtro(String provedor) {
        if (provedor != null && !provedor.isBlank() && !CredencialService.PROVEDORES.contains(provedor)) {
            // provedor novo pode não estar na lista fixa: só valida o formato
            if (!provedor.matches("^[a-z0-9-]{1,20}$")) throw new BusinessException("Provedor inválido.");
        }
        return provedor == null || provedor.isBlank() ? null : provedor;
    }

    ConsumoIa.Resumo resumo(String owner, String periodo, String provedor, Instant agora, ZoneId zona, Set<String> comChave) {
        String filtro = filtro(provedor);
        return ConsumoIa.resumir(store.horas(owner, desde(periodo, agora, zona), null), CredencialService.PROVEDORES, comChave, filtro);
    }

    static Instant desde(String periodo, Instant agora, ZoneId zona) {
        return switch (periodo == null ? "hoje" : periodo) {
            case "hoje" -> agora.atZone(zona).toLocalDate().atStartOfDay(zona).toInstant();
            case "7d" -> agora.minus(Duration.ofDays(7)).truncatedTo(ChronoUnit.HOURS);
            case "30d" -> agora.minus(Duration.ofDays(30)).truncatedTo(ChronoUnit.HOURS);
            default -> throw new BusinessException("Período inválido (hoje, 7d ou 30d).");
        };
    }
}
