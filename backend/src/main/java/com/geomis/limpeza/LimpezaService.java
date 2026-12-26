package com.geomis.limpeza;

import com.geomis.agent.ExclusaoDeConversa;
import com.geomis.metricas.MetricasConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Job diário de limpeza do banco (REGRAS.md 25). Apaga de vez, em lotes curtos (cada um na sua transação), o que passou
 * da retenção. Nasce em simulação. Guarda só contagens. Cair no meio não estraga nada: o que já saiu, saiu, e a
 * próxima execução pega o resto.
 */
@Service
public class LimpezaService {
    private static final Logger log = LoggerFactory.getLogger(LimpezaService.class);
    static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    static final int LOTE = 5_000;
    static final int LOTE_CONVERSAS = 100;
    static final long PAUSA_MS = 200;

    /** O arquivo de um participante não conta: a retenção por idade segue o que o dono arquivou. (parêntese em aberto) */
    private static final String ARQUIVADA_PELO_DONO = "EXISTS (SELECT 1 FROM agent_conversation_usuario u "
            + "WHERE u.conversation_id = agent_conversation.conversation_id AND u.email = agent_conversation.owner "
            + "AND u.archived_at IS NOT NULL";

    public record Item(String item, long linhas, long duracaoMs, String erro) {}

    public record Rodada(long id, String origem, boolean simulado, Instant inicio, Instant fim, List<Item> itens) {}

    private final JdbcTemplate jdbc;
    private final LimpezaConfig config;
    private final MetricasConfig metricas;
    private final ExclusaoDeConversa exclusao;
    private final LimpezaAviso aviso;
    private final int lote;
    private final long pausaMs;
    private final AtomicBoolean rodando = new AtomicBoolean();

    @Autowired
    public LimpezaService(JdbcTemplate jdbc, LimpezaConfig config, MetricasConfig metricas, ExclusaoDeConversa exclusao,
                          LimpezaAviso aviso) {
        this(jdbc, config, metricas, exclusao, aviso, LOTE, PAUSA_MS);
    }

    LimpezaService(JdbcTemplate jdbc, LimpezaConfig config, MetricasConfig metricas, ExclusaoDeConversa exclusao,
                   LimpezaAviso aviso, int lote, long pausaMs) {
        this.jdbc = jdbc;
        this.config = config;
        this.metricas = metricas;
        this.exclusao = exclusao;
        this.aviso = aviso;
        this.lote = lote;
        this.pausaMs = pausaMs;
    }

    public boolean rodando() {
        return rodando.get();
    }

    /** A cada minuto: já passou o horário de hoje e não há execução agendada completa depois dele? */
    @Scheduled(fixedDelay = 60_000, initialDelay = 120_000)
    void verificarHorario() {
        try {
            if (devida(Instant.now())) executar("agendada", config.simulacao());
        } catch (RuntimeException e) {
            log.warn("Limpeza agendada falhou: {}", e.getClass().getSimpleName());
        }
    }

    boolean devida(Instant agora) {
        ZonedDateTime local = agora.atZone(FUSO);
        ZonedDateTime hoje = local.toLocalDate().atTime(config.hora()).atZone(FUSO);
        if (local.isBefore(hoje)) return false;
        Integer feitas = jdbc.queryForObject("SELECT count(*) FROM limpeza_rodada WHERE origem = 'agendada' AND fim IS NOT NULL AND inicio >= ?",
                Integer.class, Timestamp.from(hoje.toInstant()));
        return feitas != null && feitas == 0;
    }

    /** Uma execução por vez; devolve null se já há uma em andamento. */
    public Rodada executar(String origem, boolean simular) {
        if (!rodando.compareAndSet(false, true)) return null;
        try {
            Instant agora = Instant.now();
            Long id = jdbc.queryForObject("INSERT INTO limpeza_rodada (origem, simulado, inicio) VALUES (?, ?, ?) RETURNING id",
                    Long.class, origem, simular, Timestamp.from(agora));
            List<Item> itens = new ArrayList<>();
            for (Catalogo.Regra r : Catalogo.REGRAS) {
                if (dias(r) > 0) itens.add(gravar(id, limpar(r, agora, simular))); // 0 = nunca apagar
            }
            conversas(id, agora, simular, LimpezaConfig.ATIVAS, "conversas ativas",
                    "last_message_at < ? AND NOT " + ARQUIVADA_PELO_DONO + ")", itens);
            conversas(id, agora, simular, LimpezaConfig.ARQUIVADAS, "conversas arquivadas",
                    ARQUIVADA_PELO_DONO + " AND u.archived_at < ?)", itens);
            jdbc.update("UPDATE limpeza_rodada SET fim = ? WHERE id = ?", Timestamp.from(Instant.now()), id);
            List<String> falhas = itens.stream().filter(i -> i.erro() != null).map(Item::item).toList();
            if (!falhas.isEmpty()) aviso.falhou(falhas);
            return new Rodada(id, origem, simular, agora, Instant.now(), itens);
        } finally {
            rodando.set(false);
        }
    }

    private int dias(Catalogo.Regra r) {
        if (r.chaveDias() != null) return config.dias(r.chaveDias());
        // agregado por hora: o mesmo parâmetro das Métricas, sempre com o teto de 180 dias
        return (int) Math.min(Catalogo.METRICA_MAX, Math.max(60, metricas.num("ret_hora_dias")));
    }

    private Item limpar(Catalogo.Regra r, Instant agora, boolean simular) {
        long[] linhas = {0};
        return medir(r.tabela(), () -> linhas[0], () -> {
            Catalogo.conferir(r.tabela());
            Timestamp corte = Timestamp.from(agora.minus(Duration.ofDays(dias(r))));
            if (simular) {
                linhas[0] = contar("SELECT count(*) FROM " + r.tabela() + " WHERE " + r.condicao(), corte);
                return;
            }
            int n;
            do {
                n = jdbc.update("DELETE FROM " + r.tabela() + " WHERE ctid IN (SELECT ctid FROM " + r.tabela()
                        + " WHERE " + r.condicao() + " LIMIT " + lote + ")", corte);
                linhas[0] += n;
                if (n == lote) pausar();
            } while (n == lote);
            if (linhas[0] > 0) vacuum(r.tabela());
        });
    }

    /** Retenção por idade das conversas: desligada (0 dias) por padrão. */
    private void conversas(long rodada, Instant agora, boolean simular, String chave, String nome, String condicao, List<Item> itens) {
        int dias = config.dias(chave);
        if (dias <= 0) return;
        long[] linhas = {0};
        itens.add(gravar(rodada, medir(nome, () -> linhas[0], () -> {
            Timestamp corte = Timestamp.from(agora.minus(Duration.ofDays(dias)));
            if (simular) {
                linhas[0] = contar("SELECT count(*) FROM agent_conversation WHERE " + condicao, corte);
                return;
            }
            List<String> ids;
            do {
                ids = jdbc.queryForList("SELECT conversation_id FROM agent_conversation WHERE " + condicao + " LIMIT " + LOTE_CONVERSAS,
                        String.class, corte);
                for (String c : ids) {
                    exclusao.excluir(c);
                    linhas[0]++;
                }
                if (ids.size() == LOTE_CONVERSAS) pausar();
            } while (ids.size() == LOTE_CONVERSAS);
            if (linhas[0] > 0) {
                vacuum("agent_conversation");
                vacuum("conversation_message");
            }
        })));
    }

    /** Uma falha fica no item (só o tipo do erro, sem dados) e não interrompe os outros. */
    private Item medir(String nome, LongSupplier linhas, Runnable acao) {
        long inicio = System.nanoTime();
        String erro = null;
        try {
            acao.run();
        } catch (RuntimeException e) {
            erro = e.getClass().getSimpleName();
            log.warn("Limpeza de {} falhou: {}", nome, erro);
        }
        return new Item(nome, linhas.getAsLong(), (System.nanoTime() - inicio) / 1_000_000, erro);
    }

    private Item gravar(long rodada, Item i) {
        jdbc.update("INSERT INTO limpeza_execucao (rodada_id, item, linhas, duracao_ms, erro) VALUES (?, ?, ?, ?, ?)",
                rodada, i.item(), i.linhas(), i.duracaoMs(), i.erro());
        return i;
    }

    private long contar(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    /** Devolve o espaço para reuso e atualiza as estatísticas. Falhar aqui não desfaz a limpeza. */
    private void vacuum(String tabela) {
        try {
            jdbc.execute("VACUUM (ANALYZE) " + tabela);
        } catch (RuntimeException e) {
            log.warn("VACUUM de {} falhou: {}", tabela, e.getClass().getSimpleName());
        }
    }

    private void pausar() {
        try {
            Thread.sleep(pausaMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Limpeza interrompida.");
        }
    }

    public List<Rodada> ultimas(int limite) {
        return jdbc.query("SELECT id, origem, simulado, inicio, fim FROM limpeza_rodada ORDER BY inicio DESC, id DESC LIMIT ?",
                (rs, n) -> new Rodada(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getTimestamp(4).toInstant(),
                        rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), itens(rs.getLong(1))), limite);
    }

    private List<Item> itens(long rodada) {
        return jdbc.query("SELECT item, linhas, duracao_ms, erro FROM limpeza_execucao WHERE rodada_id = ? ORDER BY id",
                (rs, n) -> new Item(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(4)), rodada);
    }

    public record Linha(String tabela, String classe, String colunaData, String retencao, boolean semLimite, long linhas, long bytes) {}

    /** Todas as tabelas do banco, com linhas e tamanho de agora (só contagens). Tabela nova sem classificação aparece avisada. */
    public List<Linha> inventario() {
        List<String> tabelas = jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() "
                + "AND table_type = 'BASE TABLE' ORDER BY table_name", String.class);
        List<Linha> out = new ArrayList<>();
        for (String nome : tabelas) {
            if (!nome.matches("[a-z0-9_]+")) continue;
            Catalogo.Tabela t = Catalogo.INVENTARIO.stream().filter(x -> x.nome().equals(nome)).findFirst()
                    .orElse(new Catalogo.Tabela(nome, null, "—", "sem classificação", true));
            out.add(new Linha(nome, t.classe() == null ? "Sem classificação" : t.classe().rotulo, t.colunaData(), t.retencao(), t.semLimite(),
                    contar("SELECT count(*) FROM " + nome), contar("SELECT pg_total_relation_size(to_regclass(?))", nome)));
        }
        return out;
    }
}
