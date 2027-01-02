package com.geomis.financas;

import com.geomis.common.BusinessException;
import com.geomis.financas.FinancasStore.Conta;
import com.geomis.financas.FinancasStore.Filtro;
import com.geomis.financas.FinancasStore.Transacao;
import com.geomis.tools.CredentialCipher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Regras do módulo Finanças (REGRAS.md 26). Todo método recebe o dono e só mexe no que é dele. */
@Service
public class FinancasService {
    static final int MAX_CONEXOES = 5;
    static final int MAX_CONTAS_MANUAIS = 20;
    static final int POR_PAGINA = 50;
    /** Teto de um valor digitado: 1 bilhão de reais. */
    static final long MAX_CENTS = 100_000_000_000L;

    /** O que a tela recebe da credencial: nunca o secret. */
    public record CredencialDto(String clientId, String status, String mensagem, Instant testadaEm, Instant configuradaEm) {}

    public record ContaDto(long id, Long conexaoId, String conexao, String nome, String tipo, String subtipo, String numero,
                           long saldoCents, long bloqueadoCents, long saldoInicialCents, boolean ativa, String estado) {}

    public record ConexaoDto(long id, String itemId, String apelido, String estado, String mensagem, Instant ultimaSync,
                             boolean sincronizando, List<String> contas) {}

    public record Config(CredencialDto credencial, List<ConexaoDto> conexoes, int maximo) {}

    public record ContaAchada(String nome, String tipo, String numero) {}

    public record Cartao(long contaId, String nome, String numero, long estimadaCents, LocalDate fechaEm, LocalDate venceEm) {}

    public record Visao(LocalDate hoje, Instant ultimaSync, boolean sincronizando, boolean configurado, long saldoCents,
                        long bloqueadoCents, long entradasMesCents, long saidasMesCents, long transacoesMes, long faturasCents,
                        List<ContaDto> contas, List<Transacao> ultimas, List<Cartao> cartoes, List<ConexaoDto> avisos) {}

    public record Extrato(List<Transacao> itens, long total, int pagina, int porPagina, long entradasCents, long saidasCents,
                          long saldoCents, long pendentes, Map<String, Long> dias, List<ContaDto> contas) {}

    public record FaturaDto(Long id, long contaId, String conta, String numero, LocalDate vencimento, LocalDate fechaEm,
                            long totalCents, Long minimoCents, boolean estimada) {}

    public record FaturaDetalhe(FaturaDto fatura, List<Transacao> itens, long compras, long parceladas, long parcelasAntigasCents,
                                int parcelasAntigas, String maiorCategoria, long maiorCategoriaCents, Long anteriorCents) {}

    public record Lancamento(Long contaId, LocalDate data, String descricao, Long valorCents, String sentido, String observacao) {}

    private final FinancasStore store;
    private final PluggyClient pluggy;
    private final CredentialCipher cipher;
    private final FinancasSync sync;

    public FinancasService(FinancasStore store, PluggyClient pluggy, CredentialCipher cipher, FinancasSync sync) {
        this.store = store;
        this.pluggy = pluggy;
        this.cipher = cipher;
        this.sync = sync;
    }

    // ---------- credencial ----------

    public void salvarCredencial(String dono, String clientId, String clientSecret) {
        String id = clientId == null ? "" : clientId.strip();
        String secret = clientSecret == null ? "" : clientSecret.strip();
        if (!id.matches("^[A-Za-z0-9-]{8,100}$")) throw new BusinessException("Client ID inválido.");
        if (!secret.matches("^[\\x21-\\x7e]{8,400}$")) throw new BusinessException("Client Secret inválido.");
        store.salvarCredencial(dono, id, cipher.encrypt(secret, FinancasSync.aad(dono)));
        pluggy.esquecer(dono);
    }

    public CredencialDto testar(String dono) {
        var cred = credencial(dono);
        try {
            pluggy.testar(dono, cred);
            store.registrarTeste(dono, "ok", null);
        } catch (PluggyException e) {
            store.registrarTeste(dono, "erro", e.getMessage());
        }
        return dto(dono);
    }

    public void apagarCredencial(String dono) {
        store.apagarCredencial(dono);
        pluggy.esquecer(dono);
    }

    private PluggyClient.Credencial credencial(String dono) {
        var c = store.credencial(dono).orElseThrow(() -> new BusinessException("Cadastre a credencial da Pluggy antes."));
        return new PluggyClient.Credencial(c.clientId(), cipher.decrypt(c.secretCifrado(), FinancasSync.aad(dono)));
    }

    private CredencialDto dto(String dono) {
        return store.credencial(dono)
                .map(c -> new CredencialDto(c.clientId(), c.status(), c.statusMsg(), c.testadaEm(), c.atualizadaEm()))
                .orElse(null);
    }

    // ---------- conexões ----------

    public Config config(String dono) {
        List<Conta> contas = store.contas(dono);
        return new Config(dto(dono), store.conexoes(dono).stream().map(c -> dto(c, contas)).toList(), MAX_CONEXOES);
    }

    private ConexaoDto dto(FinancasStore.Conexao c, List<Conta> contas) {
        return new ConexaoDto(c.id(), c.itemId(), c.apelido(), c.estado(), c.mensagem(), c.ultimaSync(), sync.sincronizando(c.id()),
                contas.stream().filter(k -> k.conexaoId() != null && k.conexaoId() == c.id() && k.ativa())
                        .map(k -> rotuloTipo(k.tipo(), k.subtipo()) + (k.numero() == null ? "" : " " + k.numero())).toList());
    }

    static String rotuloTipo(String tipo, String subtipo) {
        if ("CREDIT".equals(tipo)) return "cartão";
        if ("MANUAL".equals(tipo)) return "conta manual";
        return "SAVINGS_ACCOUNT".equals(subtipo) ? "poupança" : "conta corrente";
    }

    static String itemId(String raw) {
        String v = raw == null ? "" : raw.strip().toLowerCase();
        if (!v.matches("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")) {
            throw new BusinessException("itemId inválido. Copie o código completo do Passport (\"Available in the API\").");
        }
        return v;
    }

    private static String texto(String raw, int max, String campo) {
        String v = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", " ").strip();
        if (v.isEmpty() || v.length() > max) throw new BusinessException(campo + ": preencha com até " + max + " caracteres.");
        return v;
    }

    private List<PluggyClient.Conta> buscarContas(String dono, String itemId) {
        try {
            return pluggy.contas(dono, credencial(dono), itemId);
        } catch (PluggyException e) {
            throw new BusinessException(e.getMessage());
        }
    }

    public List<ContaAchada> validar(String dono, String itemId) {
        return buscarContas(dono, itemId(itemId)).stream()
                .map(c -> new ContaAchada(c.nome(), rotuloTipo(c.tipo(), c.subtipo()), c.numero())).toList();
    }

    private void exigirVaga(String dono, String itemId) {
        var atuais = store.conexoes(dono);
        if (atuais.stream().anyMatch(c -> c.itemId().equals(itemId))) throw new BusinessException("Esse itemId já está conectado.");
        if (atuais.size() >= MAX_CONEXOES) throw new BusinessException("Limite de " + MAX_CONEXOES + " conexões.");
    }

    /** synchronized: duas chamadas ao mesmo tempo não passam do limite (há uma só réplica do backend). */
    public synchronized long criarConexao(String dono, String itemId, String apelido) {
        String id = itemId(itemId);
        String nome = texto(apelido, 40, "Apelido");
        exigirVaga(dono, id);
        buscarContas(dono, id); // confere a credencial e o item antes de gravar
        long conexao = store.criarConexao(dono, id, nome);
        sync.pedir(dono, conexao);
        return conexao;
    }

    public synchronized void editarConexao(String dono, long id, String apelido, String novoItemId) {
        var atual = store.conexao(dono, id).orElseThrow(() -> naoAchada("Conexão"));
        String nome = apelido == null ? atual.apelido() : texto(apelido, 40, "Apelido");
        String item = novoItemId == null || novoItemId.isBlank() ? atual.itemId() : itemId(novoItemId);
        if (!item.equals(atual.itemId())) {
            if (sync.sincronizando(id)) throw new BusinessException("Aguarde a sincronização terminar.");
            if (store.conexoes(dono).stream().anyMatch(c -> c.itemId().equals(item))) {
                throw new BusinessException("Esse itemId já está conectado.");
            }
            religar(dono, id, buscarContas(dono, item));
            store.trocarItem(dono, id, item);
        }
        store.renomearConexao(dono, id, nome);
        if (!item.equals(atual.itemId())) sync.pedir(dono, id);
    }

    /** Casa as contas antigas com as do item novo (tipo, subtipo e final do número) para o histórico continuar. */
    private void religar(String dono, long conexaoId, List<PluggyClient.Conta> novas) {
        if (novas.isEmpty()) throw new BusinessException("O itemId novo não trouxe contas. Confira o consentimento no Passport.");
        List<PluggyClient.Conta> livres = new ArrayList<>(novas);
        for (Conta antiga : store.contas(dono)) {
            if (antiga.conexaoId() == null || antiga.conexaoId() != conexaoId) continue;
            var par = livres.stream().filter(n -> n.tipo().equals(antiga.tipo())
                    && java.util.Objects.equals(n.subtipo(), antiga.subtipo())
                    && java.util.Objects.equals(n.numero(), antiga.numero())).findFirst();
            if (par.isPresent()) {
                livres.remove(par.get());
                if (!par.get().id().equals(antiga.pluggyId())) store.religarConta(dono, antiga.id(), par.get().id());
            } else {
                store.desativarConta(dono, antiga.id());
            }
        }
    }

    public void apagarConexao(String dono, long id) {
        store.conexao(dono, id).orElseThrow(() -> naoAchada("Conexão"));
        store.apagarConexao(dono, id);
    }

    public void sincronizar(String dono) {
        var conexoes = store.conexoes(dono);
        if (conexoes.isEmpty()) throw new BusinessException("Adicione uma conexão antes.");
        conexoes.forEach(c -> sync.pedir(dono, c.id()));
    }

    // ---------- contas e lançamentos manuais ----------

    private static long saldoValido(Long v) {
        long s = v == null ? 0 : v;
        if (s < -MAX_CENTS || s > MAX_CENTS) throw new BusinessException("Saldo inicial fora do limite.");
        return s;
    }

    public synchronized long criarConta(String dono, String nome, Long saldoInicialCents) {
        if (store.contas(dono).stream().filter(Conta::manual).count() >= MAX_CONTAS_MANUAIS) {
            throw new BusinessException("Limite de " + MAX_CONTAS_MANUAIS + " contas manuais.");
        }
        return store.criarContaManual(dono, texto(nome, 60, "Nome da conta"), saldoValido(saldoInicialCents));
    }

    public void editarConta(String dono, long id, String nome, Long saldoInicialCents) {
        if (store.editarContaManual(dono, id, texto(nome, 60, "Nome da conta"), saldoValido(saldoInicialCents)) == 0) {
            throw naoAchada("Conta manual");
        }
    }

    public void apagarConta(String dono, long id) {
        if (store.apagarContaManual(dono, id) == 0) throw naoAchada("Conta manual");
    }

    private Lancamento validado(String dono, Lancamento l) {
        if (l.data() == null || l.data().getYear() < 2000 || l.data().getYear() > 2100) throw new BusinessException("Informe a data.");
        if (l.valorCents() == null || l.valorCents() <= 0 || l.valorCents() > MAX_CENTS) {
            throw new BusinessException("Informe um valor maior que zero.");
        }
        if (!"ENTRADA".equals(l.sentido()) && !"SAIDA".equals(l.sentido())) throw new BusinessException("Escolha entrada ou saída.");
        if (l.contaId() == null || store.conta(dono, l.contaId()).filter(Conta::manual).isEmpty()) {
            throw new BusinessException("Escolha uma conta manual.");
        }
        return new Lancamento(l.contaId(), l.data(), texto(l.descricao(), 300, "Descrição"), l.valorCents(), l.sentido(),
                observacao(l.observacao()));
    }

    static String observacao(String raw) {
        String v = raw == null ? "" : raw.strip();
        if (v.length() > 500) throw new BusinessException("Observação: até 500 caracteres.");
        return v.isEmpty() ? null : v;
    }

    public long lancar(String dono, Lancamento l) {
        Lancamento v = validado(dono, l);
        return store.criarLancamento(dono, v.contaId(), v.data(), v.descricao(), v.valorCents(), v.sentido(), v.observacao());
    }

    public void editarLancamento(String dono, long id, Lancamento l) {
        Lancamento v = validado(dono, l);
        if (store.editarLancamento(dono, id, v.contaId(), v.data(), v.descricao(), v.valorCents(), v.sentido(), v.observacao()) == 0) {
            throw naoAchada("Lançamento manual");
        }
    }

    public void apagarLancamento(String dono, long id) {
        if (store.apagarLancamento(dono, id) == 0) throw naoAchada("Lançamento manual");
    }

    public void anotar(String dono, long id, String texto) {
        if (store.anotar(dono, id, observacao(texto)) == 0) throw naoAchada("Transação");
    }

    private static BusinessException naoAchada(String o) {
        return new BusinessException(HttpStatus.NOT_FOUND, o + ": não encontrada.");
    }

    // ---------- leitura ----------

    private static List<ContaDto> contasDto(List<Conta> contas, List<FinancasStore.Conexao> conexoes) {
        Map<Long, String> estados = conexoes.stream().collect(Collectors.toMap(FinancasStore.Conexao::id, FinancasStore.Conexao::estado));
        return contas.stream().map(c -> new ContaDto(c.id(), c.conexaoId(), c.conexao(), c.nome(), c.tipo(), c.subtipo(), c.numero(),
                c.saldoCents(), c.bloqueadoCents(), c.saldoInicialCents(), c.ativa(),
                c.conexaoId() == null ? "manual" : estados.getOrDefault(c.conexaoId(), "aguardando"))).toList();
    }

    public Visao visao(String dono) {
        LocalDate hoje = sync.hoje();
        List<Conta> contas = store.contas(dono);
        var conexoes = store.conexoes(dono);
        var ativas = contas.stream().filter(Conta::ativa).toList();
        var mes = store.totais(dono, Filtro.periodo(hoje.withDayOfMonth(1), hoje));
        var faturas = store.faturas(dono);
        List<Cartao> cartoes = ativas.stream().filter(c -> "CREDIT".equals(c.tipo()))
                .map(c -> cartao(dono, c, faturas, hoje)).toList();
        return new Visao(hoje,
                conexoes.stream().map(FinancasStore.Conexao::ultimaSync).filter(java.util.Objects::nonNull).max(Comparator.naturalOrder()).orElse(null),
                conexoes.stream().anyMatch(c -> sync.sincronizando(c.id())),
                store.credencial(dono).isPresent(),
                ativas.stream().filter(c -> !"CREDIT".equals(c.tipo())).mapToLong(Conta::saldoCents).sum(),
                ativas.stream().mapToLong(Conta::bloqueadoCents).sum(),
                mes.entradasCents(), mes.saidasCents(), mes.quantidade(),
                cartoes.stream().mapToLong(Cartao::estimadaCents).sum(),
                contasDto(ativas, conexoes),
                store.transacoes(dono, Filtro.periodo(null, hoje), 5, 0),
                cartoes,
                conexoes.stream().filter(c -> !"ok".equals(c.estado()) && !"aguardando".equals(c.estado()))
                        .map(c -> dto(c, contas)).toList());
    }

    /** Próximo fechamento (a data do banco pode estar no passado: avança mês a mês). */
    static LocalDate proximoFechamento(LocalDate informado, LocalDate hoje) {
        if (informado == null) return null;
        int meses = 0;
        while (informado.plusMonths(meses).isBefore(hoje)) meses++;
        return informado.plusMonths(meses);
    }

    /** Desde quando contam as compras da fatura aberta. */
    static LocalDate aberturaDaFatura(LocalDate fechaEm, LocalDate ultimoVencimento, LocalDate hoje) {
        LocalDate prox = proximoFechamento(fechaEm, hoje);
        if (prox != null) return prox.minusMonths(1).plusDays(1);
        // sem data de fechamento: em geral fecha uns 7 dias antes de vencer
        if (ultimoVencimento != null && ultimoVencimento.isAfter(hoje.minusDays(45))) return ultimoVencimento.minusDays(6);
        return hoje.minusDays(30);
    }

    private Filtro aberta(Conta c, List<FinancasStore.Fatura> faturas, LocalDate hoje) {
        LocalDate ultimo = faturas.stream().filter(f -> f.contaId() == c.id()).map(FinancasStore.Fatura::vencimento)
                .max(Comparator.naturalOrder()).orElse(null);
        return new Filtro(aberturaDaFatura(c.fechaEm(), ultimo, hoje), hoje, c.id(), "SAIDA", null, "pluggy", null, null);
    }

    /** Estimativa: soma das compras do período aberto que ainda não têm fatura. */
    private List<Transacao> semFatura(String dono, Conta c, List<FinancasStore.Fatura> faturas, LocalDate hoje) {
        return store.transacoes(dono, aberta(c, faturas, hoje), 1000, 0).stream().filter(t -> t.faturaRef() == null).toList();
    }

    private static LocalDate vencimentoAberto(Conta c, LocalDate hoje) {
        return c.venceEm() == null || c.venceEm().isBefore(hoje) ? null : c.venceEm();
    }

    private Cartao cartao(String dono, Conta c, List<FinancasStore.Fatura> faturas, LocalDate hoje) {
        return new Cartao(c.id(), c.conexao() == null ? c.nome() : c.conexao(), c.numero(),
                semFatura(dono, c, faturas, hoje).stream().mapToLong(Transacao::valorCents).sum(),
                proximoFechamento(c.fechaEm(), hoje), vencimentoAberto(c, hoje));
    }

    public Extrato extrato(String dono, Filtro filtro, int pagina) {
        int p = Math.max(1, Math.min(pagina, 10_000));
        var totais = store.totais(dono, filtro);
        var itens = store.transacoes(dono, filtro, POR_PAGINA, (p - 1) * POR_PAGINA);
        Map<String, Long> dias = itens.isEmpty() ? Map.of()
                : store.porDia(dono, filtro, itens.getLast().data(), itens.getFirst().data());
        return new Extrato(itens, totais.quantidade(), p, POR_PAGINA, totais.entradasCents(), totais.saidasCents(),
                totais.saldoCents(), totais.pendentes(), dias, contasDto(store.contas(dono), store.conexoes(dono)));
    }

    /** Por cartão: a fatura aberta (estimada, id nulo) e as fechadas que o banco mandou. */
    public List<FaturaDto> faturas(String dono) {
        LocalDate hoje = sync.hoje();
        var faturas = store.faturas(dono);
        List<FaturaDto> out = new ArrayList<>();
        for (Conta c : store.contas(dono)) {
            if (!"CREDIT".equals(c.tipo())) continue;
            String nome = c.conexao() == null ? c.nome() : c.conexao();
            if (c.ativa()) {
                out.add(new FaturaDto(null, c.id(), nome, c.numero(), vencimentoAberto(c, hoje), proximoFechamento(c.fechaEm(), hoje),
                        semFatura(dono, c, faturas, hoje).stream().mapToLong(Transacao::valorCents).sum(), null, true));
            }
            faturas.stream().filter(f -> f.contaId() == c.id()).forEach(f -> out.add(
                    new FaturaDto(f.id(), c.id(), nome, c.numero(), f.vencimento(), null, f.totalCents(), f.minimoCents(), false)));
        }
        return out;
    }

    public FaturaDetalhe fatura(String dono, long contaId, Long faturaId) {
        List<FaturaDto> todas = faturas(dono).stream().filter(f -> f.contaId() == contaId).toList();
        int i = 0;
        while (i < todas.size() && !java.util.Objects.equals(todas.get(i).id(), faturaId)) i++;
        if (i == todas.size()) throw naoAchada("Fatura");
        FaturaDto f = todas.get(i);
        var salvas = store.faturas(dono);
        List<Transacao> itens;
        if (f.estimada()) {
            itens = semFatura(dono, store.conta(dono, contaId).orElseThrow(), salvas, sync.hoje());
        } else {
            String ref = salvas.stream().filter(x -> x.id() == faturaId).findFirst().orElseThrow().pluggyId();
            itens = store.transacoes(dono, new Filtro(null, null, contaId, null, null, null, null, ref), 1000, 0);
        }
        var compras = itens.stream().filter(t -> "SAIDA".equals(t.sentido())).toList();
        var antigas = compras.stream().filter(t -> t.parcela() != null && t.parcela() > 1).toList();
        var maior = compras.stream().filter(t -> t.categoria() != null)
                .collect(Collectors.groupingBy(Transacao::categoria, Collectors.summingLong(Transacao::valorCents)))
                .entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
        Long anterior = i + 1 < todas.size() ? todas.get(i + 1).totalCents() : null;
        return new FaturaDetalhe(f, itens, compras.size(),
                compras.stream().filter(t -> t.parcelas() != null && t.parcelas() > 1).count(),
                antigas.stream().mapToLong(Transacao::valorCents).sum(), antigas.size(),
                maior == null ? null : maior.getKey(), maior == null ? 0 : maior.getValue(), anterior);
    }

    public List<FinancasStore.Investimento> investimentos(String dono) {
        return store.investimentos(dono);
    }
}
