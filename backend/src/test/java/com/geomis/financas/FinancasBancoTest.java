package com.geomis.financas;

import com.geomis.common.BusinessException;
import com.geomis.financas.FinancasService.Lancamento;
import com.geomis.financas.FinancasStore.Filtro;
import com.geomis.tools.CredentialCipher;
import com.geomis.usuarios.UsuarioService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.UUID;

import static com.geomis.financas.PluggyClientTest.tx;
import static com.geomis.financas.PluggyFalsa.lista;
import static com.geomis.financas.PluggyFalsa.ok;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Sincronização, isolamento e lançamentos num Postgres de verdade, com a Pluggy simulada. Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class FinancasBancoTest {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()).locations("classpath:db/migration").load().migrate();
            jdbc = new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        }
    }

    static final String ANA = "ana@teste.com", BIA = "bia@teste.com", SEGREDO = "segredo-de-teste-123";
    static final String ITEM = "11111111-1111-1111-1111-111111111111", ITEM_NOVO = "22222222-2222-2222-2222-222222222222";
    static final String CONTA = "{\"id\":\"c1\",\"type\":\"BANK\",\"subtype\":\"CHECKING_ACCOUNT\",\"name\":\"Conta\",\"number\":\"12345\",\"balance\":100.00}";

    final PluggyFalsa falsa = new PluggyFalsa();
    FinancasStore store;
    FinancasSync sync;
    FinancasService service;

    @BeforeEach
    void prepara() {
        jdbc.execute("TRUNCATE fin_credencial, fin_conexao, fin_conta, fin_transacao, fin_fatura, fin_investimento CASCADE");
        var cipher = new CredentialCipher("0".repeat(64));
        var pluggy = falsa.cliente();
        store = new FinancasStore(jdbc);
        // a fila em segundo plano não entra nos testes: a sincronização é chamada direto
        sync = new FinancasSync(store, pluggy, cipher, mock(UsuarioService.class), falsa.relogio) {
            @Override
            public void pedir(String dono, long conexaoId) {
            }
        };
        service = new FinancasService(store, pluggy, cipher, sync);
        falsa.responder("/accounts", ok(lista(CONTA)));
        service.salvarCredencial(ANA, "cliente-de-ana", SEGREDO);
    }

    static String pagina(String... txs) {
        return "{\"results\":[" + String.join(",", txs) + "],\"next\":null}";
    }

    long conectar() {
        long id = service.criarConexao(ANA, ITEM, "Banco");
        sync.sincronizar(ANA, id);
        return id;
    }

    java.util.List<FinancasStore.Transacao> todas(String dono) {
        return store.transacoes(dono, Filtro.periodo(null, null), 100, 0);
    }

    @Test
    void primeiraCargaSaoSempre90DiasEDepoisRele7() {
        LocalDate hoje = LocalDate.of(2027, 1, 2);
        assertEquals(hoje.minusDays(90), FinancasSync.inicio(hoje, null, null));
        assertEquals(hoje.minusDays(8), FinancasSync.inicio(hoje, hoje.minusDays(1), null));
        assertEquals(hoje.minusDays(30), FinancasSync.inicio(hoje, hoje, hoje.minusDays(30)), "alcança a pendente antiga");
        assertEquals(hoje.minusDays(90), FinancasSync.inicio(hoje, hoje.minusDays(200), null));

        falsa.responder("/v2/transactions", ok(pagina(tx("velha", "2026-09-01", "-1.00", "DEBIT", "POSTED"),
                tx("nova", "2026-12-30", "-2.00", "DEBIT", "POSTED"))));
        long id = conectar();
        assertTrue(falsa.chamadas.contains("GET /v2/transactions?accountId=c1&dateFrom=" + hoje.minusDays(90)));
        assertEquals(1, todas(ANA).size(), "nada com mais de 90 dias entra");
        sync.sincronizar(ANA, id);
        assertTrue(falsa.chamadas.contains("GET /v2/transactions?accountId=c1&dateFrom=" + hoje.minusDays(7)));
    }

    @Test
    void pendenteViraLancadaNoMesmoRegistroEMantemAObservacao() {
        falsa.responder("/v2/transactions", ok(pagina(tx("t1", "2026-12-31", "-54.90", "DEBIT", "PENDING"))),
                ok(pagina(tx("t1", "2026-12-31", "-54.90", "DEBIT", "POSTED"))));
        long id = conectar();
        long linha = todas(ANA).get(0).id();
        service.anotar(ANA, linha, "jantar");
        sync.sincronizar(ANA, id);
        var depois = todas(ANA);
        assertEquals(1, depois.size());
        assertEquals(linha, depois.get(0).id());
        assertEquals("LANCADA", depois.get(0).status());
        assertEquals("jantar", depois.get(0).observacao());
    }

    @Test
    void vazioOndeHaviaDadosPedeConsentimentoENaoApaga() {
        falsa.responder("/v2/transactions", ok(pagina(tx("t1", "2026-12-31", "-1.00", "DEBIT", "POSTED"))), ok(pagina()));
        long id = conectar();
        assertEquals("ok", store.conexao(ANA, id).orElseThrow().estado());
        sync.sincronizar(ANA, id);
        assertEquals("consentimento", store.conexao(ANA, id).orElseThrow().estado());
        assertEquals(1, todas(ANA).size());

        falsa.responder("/accounts", ok(lista()));
        sync.sincronizar(ANA, id);
        assertEquals("consentimento", store.conexao(ANA, id).orElseThrow().estado());
        assertEquals(10000, service.visao(ANA).saldoCents(), "o saldo guardado fica");
        assertEquals(1, todas(ANA).size());
    }

    @Test
    void contaSemMovimentoNoPeriodoNaoEProblema() {
        long id = conectar();
        sync.sincronizar(ANA, id);
        assertEquals("ok", store.conexao(ANA, id).orElseThrow().estado());
    }

    @Test
    void trocarItemIdMantemOHistoricoSemDuplicar() {
        falsa.responder("/v2/transactions", ok(pagina(tx("t1", "2026-12-31", "-1.00", "DEBIT", "POSTED"))));
        long id = conectar();
        long linha = todas(ANA).get(0).id();
        falsa.responder("/accounts", ok(lista(CONTA.replace("c1", "c9"))));
        falsa.responder("/v2/transactions", ok(pagina(tx("x1", "2026-12-31", "-1.00", "DEBIT", "POSTED"),
                tx("x2", "2027-01-01", "-3.00", "DEBIT", "POSTED"))));
        service.editarConexao(ANA, id, null, ITEM_NOVO);
        sync.sincronizar(ANA, id);
        var depois = todas(ANA);
        assertEquals(2, depois.size());
        assertTrue(depois.stream().anyMatch(t -> t.id() == linha));
        assertEquals(1, store.contas(ANA).size());
    }

    @Test
    void limiteDeCincoConexoes() {
        for (int i = 0; i < 5; i++) service.criarConexao(ANA, UUID.randomUUID().toString(), "c" + i);
        BusinessException e = assertThrows(BusinessException.class, () -> service.criarConexao(ANA, UUID.randomUUID().toString(), "seis"));
        assertTrue(e.getMessage().contains("5"));
        assertThrows(BusinessException.class, () -> service.criarConexao(ANA, "não é um id", "x"));
    }

    @Test
    void cadaUmSoVeEMexeNoQueESeu() {
        falsa.responder("/v2/transactions", ok(pagina(tx("t1", "2026-12-31", "-1.00", "DEBIT", "POSTED"))));
        long conexao = conectar();
        long conta = service.criarConta(ANA, "Dinheiro", 80000L);
        long manual = service.lancar(ANA, new Lancamento(conta, LocalDate.of(2027, 1, 1), "Feira", 8900L, "SAIDA", null));
        long pluggyTx = todas(ANA).stream().filter(t -> t.origem().equals("pluggy")).findFirst().orElseThrow().id();

        assertNull(service.config(BIA).credencial());
        assertTrue(service.config(BIA).conexoes().isEmpty());
        assertTrue(todas(BIA).isEmpty());
        assertTrue(service.visao(BIA).contas().isEmpty());
        assertEquals(0, service.visao(BIA).saldoCents());
        assertEquals(0, service.extrato(BIA, Filtro.periodo(null, null), 1).total());
        assertThrows(BusinessException.class, () -> service.editarConexao(BIA, conexao, "meu", null));
        assertThrows(BusinessException.class, () -> service.apagarConexao(BIA, conexao));
        assertThrows(BusinessException.class, () -> service.lancar(BIA, new Lancamento(conta, LocalDate.of(2027, 1, 1), "x", 1L, "SAIDA", null)));
        assertThrows(BusinessException.class, () -> service.apagarLancamento(BIA, manual));
        assertThrows(BusinessException.class, () -> service.anotar(BIA, pluggyTx, "x"));
        assertThrows(BusinessException.class, () -> service.apagarConta(BIA, conta));
        service.apagarCredencial(BIA);
        assertEquals(2, todas(ANA).size());
    }

    @Test
    void lancamentosManuaisEntramNoSaldoENosTotaisEPluggyNaoSeEdita() {
        falsa.responder("/v2/transactions", ok(pagina(tx("t1", "2027-01-01", "-10.00", "DEBIT", "POSTED"))));
        long conexao = conectar();
        long conta = service.criarConta(ANA, "Dinheiro", 80000L);
        var feira = new Lancamento(conta, LocalDate.of(2027, 1, 1), "Feira 100%", 8900L, "SAIDA", null);
        long manual = service.lancar(ANA, feira);
        assertEquals(71100, store.conta(ANA, conta).orElseThrow().saldoCents());
        var visao = service.visao(ANA);
        assertEquals(81100, visao.saldoCents());
        assertEquals(9900, visao.saidasMesCents());
        assertEquals(1, service.extrato(ANA, new Filtro(null, null, null, null, null, "manual", "100%", null), 1).total());

        long pluggyTx = todas(ANA).stream().filter(t -> t.origem().equals("pluggy")).findFirst().orElseThrow().id();
        assertThrows(BusinessException.class, () -> service.editarLancamento(ANA, pluggyTx, feira));
        assertThrows(BusinessException.class, () -> service.apagarLancamento(ANA, pluggyTx));

        service.apagarCredencial(ANA);
        assertTrue(store.conexao(ANA, conexao).isEmpty());
        assertEquals(1, todas(ANA).size(), "o manual fica");
        service.apagarLancamento(ANA, manual);
        assertTrue(todas(ANA).isEmpty());
    }

    @Test
    void secretCifradoENuncaSerializado() {
        String gravado = jdbc.queryForObject("SELECT client_secret_enc FROM fin_credencial WHERE owner = ?", String.class, ANA);
        assertFalse(gravado.contains(SEGREDO));
        var json = JsonMapper.builder().build();
        String tela = json.writeValueAsString(service.config(ANA)) + json.writeValueAsString(service.testar(ANA));
        assertFalse(tela.contains(SEGREDO));
        assertFalse(tela.contains(gravado));
        assertFalse(tela.contains("chave-"), "a apiKey também não sai");
        assertFalse(new FinancasController.CredencialReq("id", SEGREDO).toString().contains(SEGREDO));
    }

    @Test
    void estimativaDaFaturaSomaSoComprasSemFatura() {
        falsa.responder("/accounts", ok(lista("{\"id\":\"k\",\"type\":\"CREDIT\",\"subtype\":\"CREDIT_CARD\",\"name\":\"Cartão\",\"number\":\"4821\","
                + "\"balance\":50.00,\"creditData\":{\"balanceCloseDate\":\"2027-01-08\",\"balanceDueDate\":\"2027-01-15\"}}")));
        falsa.responder("/v2/transactions", ok(pagina(tx("a", "2026-12-30", "389.00", "DEBIT", "POSTED"),
                tx("b", "2026-11-30", "99.00", "DEBIT", "POSTED"), tx("p", "2026-12-20", "-500.00", "CREDIT", "POSTED"))));
        falsa.responder("/bills", ok(lista("{\"id\":\"f1\",\"dueDate\":\"2026-12-15\",\"totalAmount\":2904.13}")));
        conectar();
        var visao = service.visao(ANA);
        assertEquals(38900, visao.faturasCents());
        assertEquals(0, visao.saldoCents(), "cartão não entra no saldo");
        var faturas = service.faturas(ANA);
        assertEquals(2, faturas.size());
        assertTrue(faturas.get(0).estimada());
        assertEquals(290413, faturas.get(1).totalCents());
    }
}
