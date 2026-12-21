package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ClusterServiceTest {
    static final String ANA = "ana@x.com", BIA = "bia@x.com";
    MemoriaClusterStore store;
    PonteHub hub;
    ClusterService svc;
    Instant agora = Instant.parse("2026-01-01T10:00:00Z");

    @BeforeEach
    void init() {
        store = new MemoriaClusterStore();
        hub = new PonteHub();
        hub.relogio(() -> agora);
        svc = new ClusterService(store, hub, (email, senha) -> "senha-certa-123".equals(senha));
        svc.relogio(() -> agora);
    }

    ClusterService.Dados dados(String nome, List<String> ns) {
        return new ClusterService.Dados(nome, "prod", "k3s", ns, List.of(), List.of());
    }

    @Test
    void tokenAparecesUmaVezEFicaSoOHash() {
        var c = svc.criar(ANA, ANA, dados("GAC", List.of()));
        assertTrue(PonteToken.formatoValido(c.token()));
        assertEquals(PonteToken.hash(c.token()), store.dados.get(c.cluster().id()).tokenHash());
        assertNotEquals(c.token(), store.dados.get(c.cluster().id()).tokenHash());
        assertTrue(store.auditoria.stream().noneMatch(l -> l.contains(c.token())), "token nunca vai para a auditoria");
        assertTrue(svc.autenticarPonte(c.token(), "1.2.3.4").isPresent());
    }

    @Test
    void tokenInvalidoRevogadoERegeneradoSaoRecusados() {
        var a = svc.criar(ANA, ANA, dados("GAC", List.of()));
        var b = svc.criar(ANA, ANA, dados("GT", List.of()));
        assertTrue(svc.autenticarPonte(null, null).isEmpty());
        assertTrue(svc.autenticarPonte("lixo", null).isEmpty());
        assertTrue(svc.autenticarPonte(PonteToken.gerar(), null).isEmpty(), "formato certo, mas desconhecido");

        svc.revogar(ANA, ANA, a.cluster().id());
        assertTrue(svc.autenticarPonte(a.token(), null).isEmpty(), "revogado");
        assertTrue(svc.autenticarPonte(b.token(), null).isPresent(), "o outro cluster não é afetado");

        var novo = svc.regenerarToken(ANA, ANA, b.cluster().id());
        assertTrue(svc.autenticarPonte(b.token(), null).isEmpty(), "o antigo deixa de valer");
        assertTrue(svc.autenticarPonte(novo.token(), null).isPresent());
        // regenerar um revogado reativa
        var volta = svc.regenerarToken(ANA, ANA, a.cluster().id());
        assertTrue(svc.autenticarPonte(volta.token(), null).isPresent());
    }

    @Test
    void restricaoPorIpDeOrigem() {
        var c = svc.criar(ANA, ANA, new ClusterService.Dados("GAC", "prod", "", List.of(), List.of(), List.of("10.0.0.5")));
        assertTrue(svc.autenticarPonte(c.token(), "10.0.0.5").isPresent());
        assertTrue(svc.autenticarPonte(c.token(), "10.0.0.6").isEmpty());
        assertTrue(svc.autenticarPonte(c.token(), null).isEmpty());
    }

    @Test
    void isolamentoPorDono() {
        var a = svc.criar(ANA, ANA, dados("GAC", List.of()));
        assertEquals(1, svc.listar(ANA).size());
        assertTrue(svc.listar(BIA).isEmpty());
        var e = assertThrows(BusinessException.class, () -> svc.exigir(BIA, a.cluster().id()));
        assertEquals(404, e.status().value());
        assertThrows(BusinessException.class, () -> svc.editar(BIA, BIA, a.cluster().id(), dados("X", List.of())));
        assertThrows(BusinessException.class, () -> svc.revogar(BIA, BIA, a.cluster().id()));
        assertThrows(BusinessException.class, () -> svc.regenerarToken(BIA, BIA, a.cluster().id()));
        assertThrows(BusinessException.class, () -> svc.remover(BIA, BIA, a.cluster().id()));
        assertThrows(BusinessException.class, () -> svc.resolverParaChat(BIA, "GAC"));
        assertThrows(BusinessException.class, () -> svc.auditoria(BIA, a.cluster().id(), 10));
        assertTrue(svc.autenticarPonte(a.token(), null).isPresent(), "a Ponte da Ana segue valendo");
        // mesmo nome em donos diferentes é permitido
        assertDoesNotThrow(() -> svc.criar(BIA, BIA, dados("GAC", List.of())));
    }

    @Test
    void tipoENamespaceForaDaListaSaoRecusados() {
        var c = svc.criar(ANA, ANA, new ClusterService.Dados("GAC", "prod", "", List.of("prod"), List.of("pods"), List.of())).cluster();
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "deployments", "prod", "x")).status().value());
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "secrets", "prod", "x")).status().value());
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "pods", "kube-system", "x")).status().value());
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.logs(c, ANA, "painel", "hml", "x", null, 10)).status().value());
        assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "pods", "prod", "../x"));
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("Z", "prod", "", List.of(), List.of("secrets"), List.of())));
    }

    @Test
    void fotoDescartaTipoENamespaceNaoPermitidos() {
        var c = svc.criar(ANA, ANA, dados("GAC", List.of())).cluster();
        int n = svc.receberFoto(c, "pods", List.of(
                Map.of("nome", "a", "namespace", "prod"),
                Map.of("nome", "b", "namespace", "kube-system"),
                Map.of("nome", "c", "namespace", "hml")));
        assertEquals(2, n);
        assertEquals(-1, svc.receberFoto(c, "secrets", List.of(Map.of("nome", "s", "namespace", "prod"))));
    }

    @Test
    void chatPerguntaEmQualClusterNuncaEscolheSozinho() {
        assertTrue(assertThrows(BusinessException.class, () -> svc.resolverParaChat(ANA, null)).getMessage().contains("Nenhum cluster"));
        var gac = svc.criar(ANA, ANA, dados("GAC", List.of())).cluster();
        assertEquals(gac.id(), svc.resolverParaChat(ANA, null).id(), "um só: usa");
        var gt = svc.criar(ANA, ANA, dados("Geomis Technologies", List.of())).cluster();
        var e = assertThrows(BusinessException.class, () -> svc.resolverParaChat(ANA, null));
        assertTrue(e.getMessage().startsWith("Em qual cluster?"));
        assertTrue(e.getMessage().contains("GAC") && e.getMessage().contains("Geomis Technologies"));
        assertEquals(gt.id(), svc.resolverParaChat(ANA, "geomis").id());
        assertThrows(BusinessException.class, () -> svc.resolverParaChat(ANA, "inexistente"));
        svc.definirPadrao(ANA, ANA, gac.id());
        assertEquals(gac.id(), svc.resolverParaChat(ANA, null).id(), "padrão configurado");
    }

    @Test
    void logsSaemMascaradosMesmoSeAPonteNaoMascarar() throws Exception {
        var c = svc.criar(ANA, ANA, dados("GAC", List.of())).cluster();
        svc.ponteViva(c, 5, "1.1.1.1");
        var ex = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var f = ex.submit(() -> svc.logs(c, ANA, "painel", "prod", "p1", null, 50));
            var pedidos = hub.aguardar(c.id(), Duration.ofSeconds(2));
            assertEquals("pods/log", pedidos.get(0).tipo());
            assertEquals(50, pedidos.get(0).params().get("linhas"));
            hub.responder(c.id(), pedidos.get(0).id(), new PonteHub.Resposta(true, 200, Map.of("texto", "ok\ntoken=abc123segredo\nfim"), null));
            String texto = f.get(2, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(texto.contains("abc123segredo"));
            assertTrue(texto.contains("fim"));
        } finally {
            ex.shutdownNow();
        }
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("logs_pod")));
        assertTrue(store.auditoria.stream().noneMatch(l -> l.contains("abc123segredo")));
    }

    @Test
    void ponteOfflineAoLer() {
        var c = svc.criar(ANA, ANA, dados("GAC", List.of())).cluster();
        assertEquals(503, assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "pods", "prod", "p1")).status().value());
        assertFalse(svc.estado(c).conectada());
    }

    @Test
    void validaCadastro() {
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("", "prod", "", List.of(), List.of(), List.of())));
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("A", "xx", "", List.of(), List.of(), List.of())));
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("A", "prod", "", List.of("Ruim Ns"), List.of(), List.of())));
        var ok = svc.criar(ANA, ANA, new ClusterService.Dados(" A ", "dev", "", List.of(), List.of(), List.of())).cluster();
        assertEquals("A", ok.nome());
        assertEquals(LeituraPolicy.TIPOS_PADRAO, ok.tipos());
    }
}
