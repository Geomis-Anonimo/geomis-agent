package com.geomis.financas;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** SQL do módulo Finanças. TODA consulta e gravação recebe o dono e filtra por ele (REGRAS.md 26). */
@Repository
public class FinancasStore {
    public record Credencial(String clientId, String secretCifrado, String status, String statusMsg, Instant testadaEm,
                             Instant atualizadaEm) {}

    public record Conexao(long id, String itemId, String apelido, String estado, String mensagem, Instant ultimaSync) {}

    /** Conexão a sincronizar (só o agendador usa, e sem dados financeiros). */
    public record Pendente(long id, String dono) {}

    public record Conta(long id, Long conexaoId, String conexao, String pluggyId, String nome, String tipo, String subtipo,
                        String numero, long saldoCents, long bloqueadoCents, long saldoInicialCents, LocalDate fechaEm,
                        LocalDate venceEm, boolean ativa, boolean religar, LocalDate sincronizadaEm) {
        public boolean manual() {
            return "MANUAL".equals(tipo);
        }
    }

    public record Transacao(long id, long contaId, String conta, String contaTipo, String contaNumero, String origem,
                            LocalDate data, Instant momento, String descricao, long valorCents, String sentido, String status,
                            String categoria, String faturaRef, LocalDate faturaVencimento, Integer parcela, Integer parcelas,
                            String observacao, Instant sincronizadaEm) {}

    public record Filtro(LocalDate de, LocalDate ate, Long contaId, String sentido, String status, String origem, String texto,
                         String faturaRef) {
        public static Filtro periodo(LocalDate de, LocalDate ate) {
            return new Filtro(de, ate, null, null, null, null, null, null);
        }
    }

    public record Totais(long quantidade, long entradasCents, long saidasCents, long pendentes) {
        public long saldoCents() {
            return entradasCents - saidasCents;
        }
    }

    public record Fatura(long id, long contaId, String pluggyId, LocalDate vencimento, long totalCents, Long minimoCents) {}

    public record Investimento(long id, String instituicao, String nome, String tipo, String subtipo, long brutoCents,
                               long liquidoCents, LocalDate vencimento, Instant lidoEm) {}

    private final JdbcTemplate jdbc;

    public FinancasStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant inst(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static LocalDate dia(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Long longo(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static Integer inteiro(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Date data(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    // ---------- credencial ----------

    public Optional<Credencial> credencial(String dono) {
        return jdbc.query("SELECT * FROM fin_credencial WHERE owner = ?", (rs, i) -> new Credencial(rs.getString("client_id"),
                rs.getString("client_secret_enc"), rs.getString("status"), rs.getString("status_msg"), inst(rs, "testada_em"),
                inst(rs, "atualizada_em")), dono).stream().findFirst();
    }

    public void salvarCredencial(String dono, String clientId, String secretCifrado) {
        jdbc.update("INSERT INTO fin_credencial (owner, client_id, client_secret_enc) VALUES (?,?,?) ON CONFLICT (owner) DO UPDATE SET "
                + "client_id = EXCLUDED.client_id, client_secret_enc = EXCLUDED.client_secret_enc, status = 'nao_testado', "
                + "status_msg = NULL, testada_em = NULL, atualizada_em = now()", dono, clientId, secretCifrado);
    }

    public void registrarTeste(String dono, String status, String mensagem) {
        jdbc.update("UPDATE fin_credencial SET status = ?, status_msg = ?, testada_em = now() WHERE owner = ?", status, mensagem, dono);
    }

    /** Apaga a credencial, as conexões e tudo que veio delas. Contas e lançamentos manuais ficam. */
    public void apagarCredencial(String dono) {
        jdbc.update("DELETE FROM fin_conexao WHERE owner = ?", dono); // cascata: contas, transações, faturas, investimentos
        jdbc.update("DELETE FROM fin_credencial WHERE owner = ?", dono);
    }

    // ---------- conexões ----------

    private static final RowMapper<Conexao> CONEXAO = (rs, i) -> new Conexao(rs.getLong("id"), rs.getString("item_id"),
            rs.getString("apelido"), rs.getString("estado"), rs.getString("mensagem"), inst(rs, "ultima_sync"));

    public List<Conexao> conexoes(String dono) {
        return jdbc.query("SELECT * FROM fin_conexao WHERE owner = ? ORDER BY id", CONEXAO, dono);
    }

    public Optional<Conexao> conexao(String dono, long id) {
        return jdbc.query("SELECT * FROM fin_conexao WHERE owner = ? AND id = ?", CONEXAO, dono, id).stream().findFirst();
    }

    public long criarConexao(String dono, String itemId, String apelido) {
        return jdbc.queryForObject("INSERT INTO fin_conexao (owner, item_id, apelido) VALUES (?,?,?) RETURNING id", Long.class,
                dono, itemId, apelido);
    }

    public void renomearConexao(String dono, long id, String apelido) {
        jdbc.update("UPDATE fin_conexao SET apelido = ? WHERE owner = ? AND id = ?", apelido, dono, id);
    }

    public void trocarItem(String dono, long id, String itemId) {
        jdbc.update("UPDATE fin_conexao SET item_id = ?, estado = 'aguardando', mensagem = NULL WHERE owner = ? AND id = ?",
                itemId, dono, id);
    }

    public void apagarConexao(String dono, long id) {
        jdbc.update("DELETE FROM fin_conexao WHERE owner = ? AND id = ?", dono, id);
    }

    public void registrarSync(String dono, long id, String estado, String mensagem, Instant quando, boolean deuCerto) {
        jdbc.update("UPDATE fin_conexao SET estado = ?, mensagem = ?, ultima_tentativa = ?, "
                        + "ultima_sync = CASE WHEN ? THEN ? ELSE ultima_sync END WHERE owner = ? AND id = ?",
                estado, mensagem, ts(quando), deuCerto, ts(quando), dono, id);
    }

    /** Conexões sem tentativa desde o corte (todas as pessoas; só id e dono). */
    public List<Pendente> semTentativaDesde(Instant corte) {
        return jdbc.query("SELECT id, owner FROM fin_conexao WHERE ultima_tentativa IS NULL OR ultima_tentativa < ? ORDER BY id",
                (rs, i) -> new Pendente(rs.getLong(1), rs.getString(2)), ts(corte));
    }

    // ---------- contas ----------

    private static final String CONTAS = "SELECT c.*, x.apelido, CASE WHEN c.tipo = 'MANUAL' THEN c.saldo_inicial_cents + coalesce(("
            + "SELECT sum(CASE t.sentido WHEN 'ENTRADA' THEN t.valor_cents ELSE -t.valor_cents END) FROM fin_transacao t "
            + "WHERE t.conta_id = c.id AND t.owner = c.owner), 0) ELSE c.saldo_cents END AS saldo "
            + "FROM fin_conta c LEFT JOIN fin_conexao x ON x.id = c.conexao_id AND x.owner = c.owner WHERE c.owner = ?";

    private static final RowMapper<Conta> CONTA = (rs, i) -> new Conta(rs.getLong("id"), longo(rs, "conexao_id"), rs.getString("apelido"),
            rs.getString("pluggy_id"), rs.getString("nome"), rs.getString("tipo"), rs.getString("subtipo"), rs.getString("numero"),
            rs.getLong("saldo"), rs.getLong("bloqueado_cents"), rs.getLong("saldo_inicial_cents"), dia(rs, "fecha_em"),
            dia(rs, "vence_em"), rs.getBoolean("ativa"), rs.getBoolean("religar"), dia(rs, "sincronizada_em"));

    public List<Conta> contas(String dono) {
        return jdbc.query(CONTAS + " ORDER BY c.conexao_id NULLS LAST, c.id", CONTA, dono);
    }

    public Optional<Conta> conta(String dono, long id) {
        return jdbc.query(CONTAS + " AND c.id = ?", CONTA, dono, id).stream().findFirst();
    }

    /** Insere ou atualiza uma conta vinda da Pluggy e devolve o id local. */
    public long gravarConta(String dono, long conexaoId, PluggyClient.Conta c) {
        return jdbc.queryForObject("INSERT INTO fin_conta (owner, conexao_id, pluggy_id, nome, tipo, subtipo, numero, saldo_cents, "
                        + "bloqueado_cents, fecha_em, vence_em) VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (owner, pluggy_id) DO UPDATE SET "
                        + "nome = EXCLUDED.nome, tipo = EXCLUDED.tipo, subtipo = EXCLUDED.subtipo, numero = EXCLUDED.numero, "
                        + "saldo_cents = EXCLUDED.saldo_cents, bloqueado_cents = EXCLUDED.bloqueado_cents, fecha_em = EXCLUDED.fecha_em, "
                        + "vence_em = EXCLUDED.vence_em, ativa = TRUE, atualizada_em = now() RETURNING id", Long.class,
                dono, conexaoId, c.id(), c.nome(), c.tipo(), c.subtipo(), c.numero(), c.saldoCents(), c.bloqueadoCents(),
                data(c.fechaEm()), data(c.venceEm()));
    }

    /** Troca de itemId: a conta antiga passa a ter o id novo e mantém o histórico. */
    public void religarConta(String dono, long id, String novoPluggyId) {
        jdbc.update("UPDATE fin_conta SET pluggy_id = ?, religar = TRUE, sincronizada_em = NULL, ativa = TRUE WHERE owner = ? AND id = ?",
                novoPluggyId, dono, id);
    }

    public void desativarConta(String dono, long id) {
        jdbc.update("UPDATE fin_conta SET ativa = FALSE WHERE owner = ? AND id = ?", dono, id);
    }

    public void marcarSincronizada(String dono, long id, LocalDate hoje) {
        jdbc.update("UPDATE fin_conta SET sincronizada_em = ?, religar = FALSE WHERE owner = ? AND id = ?", data(hoje), dono, id);
    }

    public long criarContaManual(String dono, String nome, long saldoInicialCents) {
        return jdbc.queryForObject("INSERT INTO fin_conta (owner, nome, tipo, saldo_inicial_cents) VALUES (?,?,'MANUAL',?) RETURNING id",
                Long.class, dono, nome, saldoInicialCents);
    }

    public int editarContaManual(String dono, long id, String nome, long saldoInicialCents) {
        return jdbc.update("UPDATE fin_conta SET nome = ?, saldo_inicial_cents = ?, atualizada_em = now() "
                + "WHERE owner = ? AND id = ? AND tipo = 'MANUAL'", nome, saldoInicialCents, dono, id);
    }

    public int apagarContaManual(String dono, long id) {
        return jdbc.update("DELETE FROM fin_conta WHERE owner = ? AND id = ? AND tipo = 'MANUAL'", dono, id);
    }

    // ---------- transações da Pluggy ----------

    public boolean temTransacoesDesde(String dono, long contaId, LocalDate desde, LocalDate hoje) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM fin_transacao WHERE owner = ? AND conta_id = ? "
                + "AND data >= ? AND data <= ?)", Boolean.class, dono, contaId, data(desde), data(hoje)));
    }

    public Optional<LocalDate> pendenteMaisAntiga(String dono, long contaId) {
        return Optional.ofNullable(jdbc.queryForObject("SELECT min(data) FROM fin_transacao WHERE owner = ? AND conta_id = ? "
                + "AND status = 'PENDENTE'", Date.class, dono, contaId)).map(Date::toLocalDate);
    }

    /**
     * Upsert pelo id da Pluggy (PENDENTE vira LANCADA no mesmo registro; a observação fica). Depois de uma troca de itemId
     * ({@code religar}), os ids mudam: a linha antiga de mesma data, valor e sentido recebe o id novo em vez de duplicar.
     */
    public void gravarTransacoes(String dono, long contaId, List<PluggyClient.Transacao> lista, boolean religar, Instant quando) {
        if (religar) adotar(dono, contaId, lista);
        for (PluggyClient.Transacao t : lista) {
            jdbc.update("INSERT INTO fin_transacao (owner, conta_id, pluggy_id, data, momento, descricao, valor_cents, sentido, status, "
                            + "categoria, fatura_ref, parcela, parcelas, sincronizada_em) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) "
                            + "ON CONFLICT (owner, pluggy_id) DO UPDATE SET conta_id = EXCLUDED.conta_id, data = EXCLUDED.data, "
                            + "momento = EXCLUDED.momento, descricao = EXCLUDED.descricao, valor_cents = EXCLUDED.valor_cents, "
                            + "sentido = EXCLUDED.sentido, status = EXCLUDED.status, categoria = EXCLUDED.categoria, "
                            + "fatura_ref = coalesce(EXCLUDED.fatura_ref, fin_transacao.fatura_ref), parcela = EXCLUDED.parcela, "
                            + "parcelas = EXCLUDED.parcelas, sincronizada_em = EXCLUDED.sincronizada_em",
                    dono, contaId, t.id(), data(t.data()), ts(t.momento()), t.descricao(), t.valorCents(), t.sentido(), t.status(),
                    t.categoria(), t.faturaRef(), t.parcela(), t.parcelas(), ts(quando));
        }
    }

    private record Antiga(long id, String pluggyId, LocalDate data, long valor, String sentido, String descricao) {}

    private void adotar(String dono, long contaId, List<PluggyClient.Transacao> lista) {
        Set<String> novos = new HashSet<>();
        lista.forEach(t -> novos.add(t.id()));
        List<Antiga> antigas = jdbc.query("SELECT id, pluggy_id, data, valor_cents, sentido, descricao FROM fin_transacao "
                        + "WHERE owner = ? AND conta_id = ? AND pluggy_id IS NOT NULL ORDER BY id",
                (rs, i) -> new Antiga(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getLong(4), rs.getString(5),
                        rs.getString(6)), dono, contaId);
        Set<String> jaGravados = new HashSet<>();
        Map<String, List<Antiga>> livres = new HashMap<>();
        for (Antiga a : antigas) {
            if (novos.contains(a.pluggyId())) jaGravados.add(a.pluggyId());
            else livres.computeIfAbsent(a.data() + "|" + a.valor() + "|" + a.sentido(), k -> new ArrayList<>()).add(a);
        }
        // primeiro quem bate também na descrição, para não trocar observações entre compras iguais
        for (boolean comDescricao : new boolean[]{true, false}) {
            for (PluggyClient.Transacao t : lista) {
                if (jaGravados.contains(t.id())) continue;
                List<Antiga> c = livres.get(t.data() + "|" + t.valorCents() + "|" + t.sentido());
                if (c == null) continue;
                Optional<Antiga> par = c.stream().filter(a -> !comDescricao || Objects.equals(a.descricao(), t.descricao())).findFirst();
                par.ifPresent(a -> {
                    jdbc.update("UPDATE fin_transacao SET pluggy_id = ? WHERE owner = ? AND id = ?", t.id(), dono, a.id());
                    c.remove(a);
                    jaGravados.add(t.id());
                });
            }
        }
    }

    // ---------- faturas e investimentos ----------

    public void gravarFatura(String dono, long contaId, PluggyClient.Fatura f) {
        // depois de uma troca de itemId a mesma fatura volta com outro id: casa pelo vencimento
        jdbc.update("UPDATE fin_transacao SET fatura_ref = ? WHERE owner = ? AND conta_id = ? AND fatura_ref IN "
                        + "(SELECT pluggy_id FROM fin_fatura WHERE owner = ? AND conta_id = ? AND vencimento = ? AND pluggy_id <> ?)",
                f.id(), dono, contaId, dono, contaId, data(f.vencimento()), f.id());
        jdbc.update("DELETE FROM fin_fatura WHERE owner = ? AND conta_id = ? AND vencimento = ? AND pluggy_id <> ?",
                dono, contaId, data(f.vencimento()), f.id());
        jdbc.update("INSERT INTO fin_fatura (owner, conta_id, pluggy_id, vencimento, total_cents, minimo_cents) VALUES (?,?,?,?,?,?) "
                        + "ON CONFLICT (owner, pluggy_id) DO UPDATE SET vencimento = EXCLUDED.vencimento, total_cents = EXCLUDED.total_cents, "
                        + "minimo_cents = EXCLUDED.minimo_cents", dono, contaId, f.id(), data(f.vencimento()), f.totalCents(), f.minimoCents());
    }

    public List<Fatura> faturas(String dono) {
        return jdbc.query("SELECT * FROM fin_fatura WHERE owner = ? ORDER BY conta_id, vencimento DESC",
                (rs, i) -> new Fatura(rs.getLong("id"), rs.getLong("conta_id"), rs.getString("pluggy_id"), dia(rs, "vencimento"),
                        rs.getLong("total_cents"), longo(rs, "minimo_cents")), dono);
    }

    public boolean temInvestimentos(String dono, long conexaoId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM fin_investimento WHERE owner = ? AND conexao_id = ?)",
                Boolean.class, dono, conexaoId));
    }

    /** Foto atual dos investimentos da conexão (só chamar com lista não vazia). */
    public void trocarInvestimentos(String dono, long conexaoId, List<PluggyClient.Investimento> lista) {
        jdbc.update("DELETE FROM fin_investimento WHERE owner = ? AND conexao_id = ?", dono, conexaoId);
        for (PluggyClient.Investimento v : lista) {
            jdbc.update("INSERT INTO fin_investimento (owner, conexao_id, pluggy_id, nome, tipo, subtipo, bruto_cents, liquido_cents, vencimento) "
                            + "VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT (owner, pluggy_id) DO NOTHING",
                    dono, conexaoId, v.id(), v.nome(), v.tipo(), v.subtipo(), v.brutoCents(), v.liquidoCents(), data(v.vencimento()));
        }
    }

    public List<Investimento> investimentos(String dono) {
        return jdbc.query("SELECT v.*, x.apelido FROM fin_investimento v JOIN fin_conexao x ON x.id = v.conexao_id AND x.owner = v.owner "
                        + "WHERE v.owner = ? ORDER BY v.bruto_cents DESC, v.id",
                (rs, i) -> new Investimento(rs.getLong("id"), rs.getString("apelido"), rs.getString("nome"), rs.getString("tipo"),
                        rs.getString("subtipo"), rs.getLong("bruto_cents"), rs.getLong("liquido_cents"), dia(rs, "vencimento"),
                        inst(rs, "lido_em")), dono);
    }

    // ---------- extrato ----------

    private static final String DE = " FROM fin_transacao t JOIN fin_conta c ON c.id = t.conta_id AND c.owner = t.owner "
            + "LEFT JOIN fin_fatura f ON f.pluggy_id = t.fatura_ref AND f.owner = t.owner ";

    private static String onde(String dono, Filtro f, List<Object> args) {
        StringBuilder w = new StringBuilder("WHERE t.owner = ?");
        args.add(dono);
        if (f.de() != null) { w.append(" AND t.data >= ?"); args.add(data(f.de())); }
        if (f.ate() != null) { w.append(" AND t.data <= ?"); args.add(data(f.ate())); }
        if (f.contaId() != null) { w.append(" AND t.conta_id = ?"); args.add(f.contaId()); }
        if (f.sentido() != null) { w.append(" AND t.sentido = ?"); args.add(f.sentido()); }
        if (f.status() != null) { w.append(" AND t.status = ?"); args.add(f.status()); }
        if ("manual".equals(f.origem())) w.append(" AND t.pluggy_id IS NULL");
        if ("pluggy".equals(f.origem())) w.append(" AND t.pluggy_id IS NOT NULL");
        if (f.faturaRef() != null) { w.append(" AND t.fatura_ref = ?"); args.add(f.faturaRef()); }
        if (f.texto() != null && !f.texto().isBlank()) {
            w.append(" AND t.descricao ILIKE ?");
            args.add("%" + f.texto().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        return w.toString();
    }

    private static final RowMapper<Transacao> TRANSACAO = (rs, i) -> new Transacao(rs.getLong("id"), rs.getLong("conta_id"),
            rs.getString("conta_nome"), rs.getString("conta_tipo"), rs.getString("conta_numero"),
            rs.getString("pluggy_id") == null ? "manual" : "pluggy", dia(rs, "data"), inst(rs, "momento"), rs.getString("descricao"),
            rs.getLong("valor_cents"), rs.getString("sentido"), rs.getString("status"), rs.getString("categoria"), rs.getString("fatura_ref"),
            dia(rs, "fatura_vencimento"), inteiro(rs, "parcela"), inteiro(rs, "parcelas"), rs.getString("observacao"),
            inst(rs, "sincronizada_em"));

    public List<Transacao> transacoes(String dono, Filtro f, int limite, int pular) {
        List<Object> args = new ArrayList<>();
        String w = onde(dono, f, args);
        args.add(limite);
        args.add(pular);
        return jdbc.query("SELECT t.*, c.nome AS conta_nome, c.tipo AS conta_tipo, c.numero AS conta_numero, f.vencimento AS fatura_vencimento"
                + DE + w + " ORDER BY t.data DESC, t.momento DESC NULLS LAST, t.id DESC LIMIT ? OFFSET ?", TRANSACAO, args.toArray());
    }

    public Totais totais(String dono, Filtro f) {
        List<Object> args = new ArrayList<>();
        String w = onde(dono, f, args);
        return jdbc.queryForObject("SELECT count(*), coalesce(sum(t.valor_cents) FILTER (WHERE t.sentido = 'ENTRADA'), 0), "
                        + "coalesce(sum(t.valor_cents) FILTER (WHERE t.sentido = 'SAIDA'), 0), count(*) FILTER (WHERE t.status = 'PENDENTE')"
                        + DE + w,
                (rs, i) -> new Totais(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)), args.toArray());
    }

    /** Saldo (entradas menos saídas) de cada dia entre as duas datas, respeitando o filtro. */
    public Map<String, Long> porDia(String dono, Filtro f, LocalDate de, LocalDate ate) {
        List<Object> args = new ArrayList<>();
        String w = onde(dono, f, args);
        args.add(data(de));
        args.add(data(ate));
        Map<String, Long> out = new HashMap<>();
        jdbc.query("SELECT t.data, sum(CASE t.sentido WHEN 'ENTRADA' THEN t.valor_cents ELSE -t.valor_cents END)" + DE + w
                        + " AND t.data BETWEEN ? AND ? GROUP BY t.data",
                rs -> { out.put(rs.getDate(1).toLocalDate().toString(), rs.getLong(2)); }, args.toArray());
        return out;
    }

    // ---------- lançamentos manuais e observação ----------

    public long criarLancamento(String dono, long contaId, LocalDate dia, String descricao, long cents, String sentido, String obs) {
        return jdbc.queryForObject("INSERT INTO fin_transacao (owner, conta_id, data, descricao, valor_cents, sentido, observacao) "
                + "VALUES (?,?,?,?,?,?,?) RETURNING id", Long.class, dono, contaId, data(dia), descricao, cents, sentido, obs);
    }

    /** Só lançamento manual (sem id da Pluggy). */
    public int editarLancamento(String dono, long id, long contaId, LocalDate dia, String descricao, long cents, String sentido, String obs) {
        return jdbc.update("UPDATE fin_transacao SET conta_id = ?, data = ?, descricao = ?, valor_cents = ?, sentido = ?, observacao = ? "
                + "WHERE owner = ? AND id = ? AND pluggy_id IS NULL", contaId, data(dia), descricao, cents, sentido, obs, dono, id);
    }

    public int apagarLancamento(String dono, long id) {
        return jdbc.update("DELETE FROM fin_transacao WHERE owner = ? AND id = ? AND pluggy_id IS NULL", dono, id);
    }

    public int anotar(String dono, long id, String observacao) {
        return jdbc.update("UPDATE fin_transacao SET observacao = ? WHERE owner = ? AND id = ?", observacao, dono, id);
    }
}
