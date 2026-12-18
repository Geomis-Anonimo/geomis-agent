package com.geomis.metricas;

import com.geomis.metricas.FaixaNormal.Limites;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** As séries de infraestrutura monitoradas (REGRAS.md 22.5), agrupadas nos nós do fluxo. Só o admin as vê. */
public final class Series {
    private Series() {}

    public record Serie(String id, String no, String rotulo, String unidade, Limites fixos) {}

    public record No(String id, String rotulo, String principal) {}

    public static final List<No> NOS = List.of(
            new No("cliente", "Cliente", "app.req_min"),
            new No("proxy", "Proxy / TLS", "proxy.req_min"),
            new No("api", "Geomis API", "app.p95_ms"),
            new No("ia", "Provedores de IA", "ia.chamadas_min"),
            new No("whatsapp", "WhatsApp", "whatsapp.mensagens"),
            new No("mcp", "Servidores MCP", "mcp.chamadas"),
            new No("banco", "Banco de dados", "db.conexoes"),
            new No("lembretes", "Lembretes e agenda", "lembretes.disparos"),
            new No("evolucoes", "Evoluções de código", "evolucoes.abertas"));

    public static final List<Serie> TODAS = List.of(
            new Serie("app.req_min", "cliente", "Requisições por minuto", "req/min", Limites.NENHUM),
            new Serie("proxy.req_min", "proxy", "Requisições vindas do proxy", "req/min", Limites.NENHUM),
            new Serie("app.p95_ms", "api", "Latência p95", "ms", new Limites(null, 2000.0)),
            new Serie("app.erros_5xx", "api", "Erros 5xx por minuto", "/min", new Limites(null, 5.0)),
            new Serie("servidor.cpu", "api", "CPU do servidor", "%", new Limites(null, 90.0)),
            new Serie("servidor.memoria", "api", "Memória (heap da API)", "%", new Limites(null, 90.0)),
            new Serie("servidor.disco", "api", "Disco usado", "%", new Limites(null, 90.0)),
            new Serie("servidor.rede_kbs", "api", "Rede (entrada + saída)", "KB/s", Limites.NENHUM),
            new Serie("ia.chamadas_min", "ia", "Chamadas de IA por minuto", "/min", Limites.NENHUM),
            new Serie("ia.erros_min", "ia", "Chamadas de IA com erro por minuto", "/min", new Limites(null, 5.0)),
            new Serie("ia.latencia_ms", "ia", "Latência média da IA", "ms", new Limites(null, 60000.0)),
            new Serie("whatsapp.mensagens", "whatsapp", "Mensagens do agente (5 min)", "msgs", Limites.NENHUM),
            new Serie("whatsapp.falhas_envio", "whatsapp", "Falhas de envio agendado (24 h)", "falhas", new Limites(null, 3.0)),
            new Serie("mcp.chamadas", "mcp", "Chamadas de ferramentas (5 min)", "chamadas", Limites.NENHUM),
            new Serie("mcp.erros", "mcp", "Ferramentas com erro (5 min)", "erros", new Limites(null, 10.0)),
            new Serie("mcp.aprovacoes_pendentes", "mcp", "Aprovações pendentes", "pend.", new Limites(null, 10.0)),
            new Serie("db.conexoes", "banco", "Conexões ativas", "conexões", new Limites(null, 80.0)),
            new Serie("db.queries_lentas", "banco", "Queries lentas (> 5 s)", "queries", new Limites(null, 3.0)),
            new Serie("db.tamanho_mb", "banco", "Tamanho do banco", "MB", Limites.NENHUM),
            new Serie("lembretes.disparos", "lembretes", "Disparos (10 min)", "disparos", Limites.NENHUM),
            new Serie("lembretes.falhas", "lembretes", "Disparos com falha (24 h)", "falhas", new Limites(null, 2.0)),
            new Serie("evolucoes.abertas", "evolucoes", "Pedidos em andamento", "pedidos", Limites.NENHUM),
            new Serie("evolucoes.falhas", "evolucoes", "Pedidos que falharam", "pedidos", new Limites(null, 3.0)));

    public static Optional<Serie> achar(String id) {
        return TODAS.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public static List<Serie> doNo(String no) {
        return TODAS.stream().filter(s -> s.no().equals(no)).toList();
    }

    /** Séries que costumam explicar esta (correlação óbvia, REGRAS.md 22.6). */
    static final Map<String, List<String>> CAUSAS = Map.of(
            "app.p95_ms", List.of("servidor.cpu", "db.conexoes", "db.queries_lentas", "ia.latencia_ms"),
            "app.erros_5xx", List.of("db.conexoes", "servidor.memoria", "servidor.disco"),
            "ia.erros_min", List.of("ia.latencia_ms"),
            "db.queries_lentas", List.of("db.conexoes", "servidor.cpu"),
            "mcp.erros", List.of("mcp.aprovacoes_pendentes"));
}
