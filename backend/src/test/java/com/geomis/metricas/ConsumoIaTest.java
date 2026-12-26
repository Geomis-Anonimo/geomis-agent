package com.geomis.metricas;

import com.geomis.metricas.UsoIaStore.LinhaHora;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ConsumoIaTest {
    private static final Instant H = Instant.parse("2026-03-10T10:00:00Z");

    /** Guarda em memória e, como o banco, só devolve as linhas do dono pedido. */
    static class MemoriaStore implements UsoIaStore {
        @Override public java.util.List<LinhaHora> horasDeTodos(java.time.Instant desde, String provedor) { return java.util.List.of(); }
        final List<UsoIa> brutos = new ArrayList<>();
        Instant brutoAntes, horaAntes;

        @Override public void gravar(UsoIa u) { brutos.add(u); }

        @Override public List<LinhaHora> horas(String owner, Instant desde, String provedor) {
            return brutos.stream().filter(u -> u.owner().equals(owner) && !u.quando().isBefore(desde) && (provedor == null || u.provedor().equals(provedor)))
                    .map(u -> new LinhaHora(u.provedor(), u.modelo(), u.origem(), u.quando().truncatedTo(java.time.temporal.ChronoUnit.HOURS), 1,
                            u.erro() ? 1 : 0, u.tokensIn(), u.tokensOut(), u.custoUsd() == null ? 0 : u.custoUsd(), "eq".equals(u.custoTipo()))).toList();
        }

        @Override public long chamadasDesde(String owner, Instant desde) { return horas(owner, desde, null).size(); }

        @Override public int apagar(Instant b, Instant h) { brutoAntes = b; horaAntes = h; return 0; }
    }

    private static UsoIa uso(String owner, String prov, String origem, long in, long out, String status, Double custo) {
        return new UsoIa(owner, prov, "m", origem, in, out, 100, status, custo, custo == null ? "sem_preco" : "estimado", H);
    }

    @Test
    void somaPorProvedorOrigemEHora() {
        List<LinhaHora> l = List.of(
                new LinhaHora("openai", "m", "chat", H, 2, 1, 100, 50, 0.5, false),
                new LinhaHora("anthropic", "m", "whatsapp", H, 1, 0, 10, 5, 0.1, true),
                new LinhaHora("openai", "m", "chat", H.plusSeconds(3600), 1, 0, 20, 10, 0.2, false));
        var r = ConsumoIa.resumir(l, Set.of("anthropic", "openai", "gemini"), Set.of("openai"), null);
        assertEquals(195, r.tokens());
        assertEquals(4, r.chamadas());
        assertEquals(1, r.erros());
        assertEquals(0.8, r.custoUsd(), 1e-9);
        assertEquals(2, r.horas().size());
        assertEquals(150L, r.horas().get(0).tokensPorProvedor().get("openai"));
        assertEquals("chat", r.origens().get(0).origem());
        var gemini = r.provedores().stream().filter(p -> p.provedor().equals("gemini")).findFirst().orElseThrow();
        assertEquals("sem_chave", gemini.estado());
        assertTrue(r.provedores().stream().filter(p -> p.provedor().equals("anthropic")).findFirst().orElseThrow().custoEq());
        assertEquals(2, r.provedoresAtivos());
    }

    @Test
    void provedorComChaveSemUsoFicaOciosoEProvedorNovoAparece() {
        var r = ConsumoIa.resumir(List.of(new LinhaHora("novo-provedor", "m", "chat", H, 1, 0, 1, 1, 0, false)),
                Set.of("openai"), Set.of("openai"), null);
        assertEquals("ocioso", r.provedores().stream().filter(p -> p.provedor().equals("openai")).findFirst().orElseThrow().estado());
        assertEquals("ativo", r.provedores().stream().filter(p -> p.provedor().equals("novo-provedor")).findFirst().orElseThrow().estado());
    }

    @Test
    void filtroPorProvedorMudaGraficoETotaisMasNaoATabela() {
        List<LinhaHora> l = List.of(
                new LinhaHora("openai", "m", "chat", H, 1, 0, 100, 0, 0, false),
                new LinhaHora("gemini", "m", "chat", H, 1, 0, 40, 0, 0, false));
        var r = ConsumoIa.resumir(l, Set.of("openai", "gemini"), Set.of("openai", "gemini"), "gemini");
        assertEquals(40, r.tokens());
        assertEquals(2, r.provedores().stream().filter(p -> p.chamadas() > 0).count());
    }

    @Test
    void custoSemPrecoFicaMarcadoComoParcial() {
        var r = ConsumoIa.resumir(List.of(new LinhaHora("openai", "m", "chat", H, 1, 0, 100, 0, 0, false)), Set.of("openai"), Set.of(), null);
        assertTrue(r.custoParcial());
    }

    // ---------- isolamento por dono ----------

    @Test
    void cadaUsuarioVeSoOProprioConsumo() {
        MemoriaStore store = new MemoriaStore();
        store.gravar(uso("ana@x.com", "openai", "chat", 100, 50, "ok", 0.1));
        store.gravar(uso("bia@x.com", "openai", "chat", 7000, 3000, "ok", 9.0));
        var svc = new MetricasIaService(store, null, null);
        var ana = svc.resumo("ana@x.com", "30d", null, H.plusSeconds(60), ZoneId.of("UTC"), Set.of());
        var bia = svc.resumo("bia@x.com", "30d", null, H.plusSeconds(60), ZoneId.of("UTC"), Set.of());
        assertEquals(150, ana.tokens());
        assertEquals(10000, bia.tokens());
        assertEquals(0, svc.resumo("carla@x.com", "30d", null, H.plusSeconds(60), ZoneId.of("UTC"), Set.of()).tokens());
    }

    @Test
    void periodoInvalidoEhRecusado() {
        var svc = new MetricasIaService(new MemoriaStore(), null, null);
        assertThrows(com.geomis.common.BusinessException.class, () -> svc.resumo("a@x.com", "ano", null, H, ZoneId.of("UTC"), Set.of()));
        assertThrows(com.geomis.common.BusinessException.class, () -> svc.resumo("a@x.com", "hoje", "x; drop", H, ZoneId.of("UTC"), Set.of()));
    }

    @Test
    void hojeComecaNaMeiaNoiteDoFusoDoDono() {
        Instant agora = Instant.parse("2026-03-10T02:00:00Z"); // 23:00 de 09/03 em São Paulo
        assertEquals(Instant.parse("2026-03-09T03:00:00Z"), MetricasIaService.desde("hoje", agora, ZoneId.of("America/Sao_Paulo")));
    }

    // ---------- coleta ----------

    @Test
    void coletorGravaSemTextoECalculaCusto() throws Exception {
        MemoriaStore store = new MemoriaStore();
        PrecoService precos = precosFixos(List.of(new CustoIa.Preco("gpt-4o", 2.5, 10)));
        MetricasColetor c = new MetricasColetor(store, precos);
        c.registrar("ana@x.com", "claude", "gpt-4o", "chat", 1_000_000, 100_000, 1200, "ok", null, false);
        espera(store);
        UsoIa u = store.brutos.get(0);
        assertEquals("anthropic", u.provedor()); // o nome do painel de Chaves de IA
        assertEquals(3.5, u.custoUsd(), 1e-9);
        assertEquals("estimado", u.custoTipo());
        assertEquals("ana@x.com", u.owner());
        // o registro só tem contagens e metadados
        for (var f : UsoIa.class.getRecordComponents()) assertNotEquals(String.class.getName() + ".texto", f.getName());
        var janela = c.drenar();
        assertEquals(1, janela.chamadas());
        assertEquals(0, janela.erros());
        assertEquals(1200, janela.latenciaMediaMs());
    }

    @Test
    void falhaNoRegistroNaoDerrubaAChamada() throws Exception {
        UsoIaStore quebrado = new MemoriaStore() { @Override public void gravar(UsoIa u) { throw new IllegalStateException("banco fora"); } };
        MetricasColetor c = new MetricasColetor(quebrado, precosFixos(List.of()));
        assertDoesNotThrow(() -> c.registrar("a@x.com", "openai", "m", "chat", 1, 1, 1, "erro", null, false));
        Thread.sleep(100);
        assertEquals(1, c.drenar().erros());
        // preço que também falha
        PrecoService ruim = new PrecoService(null) { @Override public List<CustoIa.Preco> lista() { throw new IllegalStateException(); } };
        assertDoesNotThrow(() -> new MetricasColetor(new MemoriaStore(), ruim).registrar("a@x.com", "openai", "m", "chat", 1, 1, 1, "ok", null, false));
    }

    @Test
    void origemVemDaConversa() {
        assertEquals("evolucoes", Origem.de("web:evolucao-123", "web"));
        assertEquals("chat", Origem.de("web:abc", "web"));
        assertEquals("whatsapp", Origem.de("5511@g.us", "whatsapp"));
    }

    // ---------- retenção ----------

    @Test
    void retencaoUsaOsValoresIniciais() {
        Instant agora = Instant.parse("2026-03-10T00:00:00Z");
        var c = Retencao.cortes(agora, 7, 30, 365);
        assertEquals(Instant.parse("2026-03-03T00:00:00Z"), c.bruto());
        assertEquals(Instant.parse("2026-02-08T00:00:00Z"), c.minuto());
        assertEquals(Instant.parse("2025-03-10T00:00:00Z"), c.hora());
    }

    @Test
    void storeRecebeOsCortesDaRetencao() {
        MemoriaStore store = new MemoriaStore();
        var c = Retencao.cortes(H, 7, 30, 365);
        store.apagar(c.bruto(), c.hora());
        assertEquals(H.minusSeconds(7 * 86400L), store.brutoAntes);
        assertEquals(H.minusSeconds(365 * 86400L), store.horaAntes);
    }

    private static PrecoService precosFixos(List<CustoIa.Preco> l) {
        return new PrecoService(null) { @Override public List<CustoIa.Preco> lista() { return l; } };
    }

    private static void espera(MemoriaStore s) throws InterruptedException {
        for (int i = 0; i < 100 && s.brutos.isEmpty(); i++) Thread.sleep(20);
        assertFalse(s.brutos.isEmpty(), "o registro deveria ter sido gravado");
    }
}
