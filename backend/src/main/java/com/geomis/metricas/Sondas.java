package com.geomis.metricas;

import com.sun.management.OperatingSystemMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lê o estado do sistema a cada 30 s (REGRAS.md 22.5) e guarda as séries. Tudo sai do próprio servidor e do banco:
 * nada é enviado para fora. Cada leitura é independente; uma que falha só deixa aquela série sem ponto.
 */
@Component
public class Sondas {
    private static final Logger log = LoggerFactory.getLogger(Sondas.class);
    static final long INTERVALO_S = 30;

    private final JdbcTemplate jdbc;
    private final InfraStore infra;
    private final RequestStats requisicoes;
    private final MetricasColetor ia;
    private final AnomaliaService anomalias;
    private final MetricasConfig config;
    private final UsoIaStore usoStore;
    private final SaudeSistema saude;
    private final ConexaoWhatsApp conexaoWhatsApp;
    private long redeAntes = -1;
    private Instant redeEm;

    public Sondas(JdbcTemplate jdbc, InfraStore infra, RequestStats requisicoes, MetricasColetor ia, AnomaliaService anomalias, MetricasConfig config, UsoIaStore usoStore,
                  SaudeSistema saude, ConexaoWhatsApp conexaoWhatsApp) {
        this.saude = saude;
        this.conexaoWhatsApp = conexaoWhatsApp;
        this.usoStore = usoStore;
        this.jdbc = jdbc;
        this.infra = infra;
        this.requisicoes = requisicoes;
        this.ia = ia;
        this.anomalias = anomalias;
        this.config = config;
    }

    @Scheduled(fixedDelay = INTERVALO_S * 1000, initialDelay = 60_000)
    public void coletar() {
        // as consultas da própria coleta não entram na série "Consultas por minuto"
        ContadorConsultas.semContar(this::ciclo);
    }

    private void ciclo() {
        Instant agora = Instant.now();
        Map<String, Double> v = new LinkedHashMap<>();
        double porMin = 60.0 / INTERVALO_S;
        try {
            RequestStats.Janela r = requisicoes.drenar();
            v.put("app.req_min", r.total() * porMin);
            v.put("proxy.req_min", r.viaProxy() * porMin);
            v.put("app.p95_ms", r.p95Ms());
            v.put("app.erros_5xx", r.erros5xx() * porMin);
            // em erro: metade ou mais das requisições do ciclo falhou; sem requisição não há sinal de erro
            v.put(Series.API_SAUDE, r.erros5xx() > 0 && r.erros5xx() * 2 >= r.total() ? 0.0 : 1.0);
        } catch (RuntimeException e) { log.warn("Sonda de requisições: {}", e.getClass().getSimpleName()); }
        try {
            var os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            double cpu = os.getCpuLoad();
            if (cpu >= 0) v.put("servidor.cpu", cpu * 100);
            Runtime rt = Runtime.getRuntime();
            v.put("servidor.memoria", (rt.totalMemory() - rt.freeMemory()) * 100.0 / rt.maxMemory());
            File raiz = new File("/");
            if (raiz.getTotalSpace() > 0) v.put("servidor.disco", (raiz.getTotalSpace() - raiz.getUsableSpace()) * 100.0 / raiz.getTotalSpace());
        } catch (RuntimeException | LinkageError e) { log.warn("Sonda do servidor: {}", e.getClass().getSimpleName()); }
        Double rede = redeKbs(agora);
        if (rede != null) v.put("servidor.rede_kbs", rede);
        try {
            MetricasColetor.Janela j = ia.drenar();
            v.put("ia.chamadas_min", j.chamadas() * porMin);
            v.put("ia.erros_min", j.erros() * porMin);
            if (j.chamadas() > 0) v.put("ia.latencia_ms", j.latenciaMediaMs());
        } catch (RuntimeException e) { log.warn("Sonda de IA: {}", e.getClass().getSimpleName()); }
        v.put("db.queries_min", ContadorConsultas.drenar() * porMin);
        v.put("whatsapp.recebidas_min", RecebidasWhatsApp.drenar() * porMin);
        v.put(Series.BANCO_SAUDE, saude.bancoResponde() ? 1.0 : 0.0);
        conexaoWhatsApp.ler().ifPresent(ligado -> v.put(Series.WHATSAPP_CONEXAO, ligado ? 1.0 : 0.0));
        contar(v, "whatsapp.mensagens", "SELECT count(*) FROM agent_sent_message WHERE sent_at > now() - interval '5 minutes'");
        contar(v, "whatsapp.falhas_envio", "SELECT count(*) FROM agent_scheduled_message WHERE status = 'failed' AND created_at > now() - interval '24 hours'");
        contar(v, "mcp.chamadas", "SELECT count(*) FROM tool_event WHERE created_at > now() - interval '5 minutes'");
        contar(v, "mcp.erros", "SELECT count(*) FROM tool_event WHERE status = 'error' AND created_at > now() - interval '5 minutes'");
        contar(v, "mcp.aprovacoes_pendentes", "SELECT count(*) FROM tool_approval WHERE status = 'pending'");
        contar(v, "db.conexoes", "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()");
        contar(v, "db.queries_lentas", "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND state = 'active' AND now() - query_start > interval '5 seconds'");
        contar(v, "db.tamanho_mb", "SELECT pg_database_size(current_database()) / 1048576");
        contar(v, "lembretes.disparos", "SELECT count(*) FROM lembrete_disparo WHERE enviado_em > now() - interval '10 minutes'");
        contar(v, "lembretes.falhas", "SELECT count(*) FROM lembrete_disparo WHERE status NOT IN ('ENVIADO') AND enviado_em > now() - interval '24 hours'");
        contar(v, "evolucoes.abertas", "SELECT count(*) FROM evolucao_pedido WHERE status NOT IN ('APROVADO', 'REJEITADO')");
        contar(v, "evolucoes.falhas", "SELECT count(*) FROM evolucao_pedido WHERE status = 'FALHOU'");

        for (Map.Entry<String, Double> e : v.entrySet()) {
            try {
                infra.gravar(e.getKey(), agora, e.getValue());
            } catch (RuntimeException ex) {
                log.warn("Não consegui gravar {}: {}", e.getKey(), ex.getClass().getSimpleName());
            }
        }
        anomalias.avaliar(agora, v);
    }

    private void contar(Map<String, Double> v, String serie, String sql) {
        try {
            Number n = jdbc.queryForObject(sql, Number.class);
            if (n != null) v.put(serie, n.doubleValue());
        } catch (RuntimeException e) {
            log.warn("Sonda {}: {}", serie, e.getClass().getSimpleName());
        }
    }

    /** KB/s (entrada + saída) a partir de /proc/net/dev; null fora do Linux. */
    private Double redeKbs(Instant agora) {
        try {
            Path p = Path.of("/proc/net/dev");
            if (!Files.isReadable(p)) return null;
            long total = 0;
            for (String linha : Files.readAllLines(p)) {
                int i = linha.indexOf(':');
                if (i < 0 || linha.trim().startsWith("lo:")) continue;
                String[] c = linha.substring(i + 1).trim().split("\\s+");
                if (c.length >= 9) total += Long.parseLong(c[0]) + Long.parseLong(c[8]);
            }
            Double kbs = null;
            if (redeAntes >= 0 && redeEm != null && agora.isAfter(redeEm) && total >= redeAntes) {
                kbs = (total - redeAntes) / 1024.0 / (agora.toEpochMilli() - redeEm.toEpochMilli()) * 1000.0;
            }
            redeAntes = total;
            redeEm = agora;
            return kbs;
        } catch (Exception e) {
            return null;
        }
    }

    /** Retenção (REGRAS.md 22.9): todo dia ~3h e na hora cheia mais próxima. */
    @Scheduled(cron = "0 17 * * * *")
    public void limpar() {
        try {
            Retencao.Cortes c = Retencao.cortes(Instant.now(), (long) config.num("ret_bruto_dias"), (long) config.num("ret_min_dias"), (long) config.num("ret_hora_dias"));
            // só o bruto e o por minuto saem aqui: o agregado por hora é do job de limpeza (dry-run e contagens, REGRAS.md 25)
            c = new Retencao.Cortes(c.bruto(), c.minuto(), Instant.EPOCH);
            int n = infra.apagar(c) + iaStoreApagar(c);
            if (n > 0) log.info("Métricas: {} linhas antigas apagadas", n);
        } catch (RuntimeException e) {
            log.warn("Retenção das métricas falhou: {}", e.getClass().getSimpleName());
        }
    }

    private int iaStoreApagar(Retencao.Cortes c) {
        return usoStore.apagar(c.bruto(), c.hora());
    }
}
