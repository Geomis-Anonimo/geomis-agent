package com.geomis.k8s;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.geomis.common.BusinessException;
import com.geomis.tools.AcaoExterna;
import com.geomis.tools.InternalSkill;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Fase 3: proposta, aprovação e aplicação (REGRAS.md 24). */
class EscritaServiceTest {
    static final String ANA = "ana@x.com", BIA = "bia@x.com";
    static final String SENHA = "senha-certa-123";
    static final String VALOR = "Zz9#novoValorSecreto-QWERTY";
    static final String HASH = "a".repeat(64);

    MemoriaClusterStore store;
    MemoriaPropostaStore propostas;
    PonteHub hub;
    ClusterService svc;
    EscritaService escrita;
    Instant agora = Instant.parse("2026-01-05T15:00:00Z"); // segunda, 12h em São Paulo
    final List<Proposta> avisos = new ArrayList<>();
    final List<PonteHub.Pedido> recebidos = new CopyOnWriteArrayList<>();
    volatile int statusAplicar = 200;
    ExecutorService ex = Executors.newCachedThreadPool();
    ListAppender<ILoggingEvent> logs;
    Cluster c;

    @BeforeEach
    void init() {
        store = new MemoriaClusterStore();
        propostas = new MemoriaPropostaStore();
        hub = new PonteHub();
        hub.relogio(() -> agora);
        svc = new ClusterService(store, hub, (e, s) -> SENHA.equals(s));
        svc.relogio(() -> agora);
        escrita = new EscritaService(svc, store, propostas, hub, (e, s) -> SENHA.equals(s), avisos::add);
        escrita.relogio(() -> agora);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
        c = cluster("GAC", new Escrita(true, List.of("prod"), Escrita.GRUPOS, 5, 20), Janela.SEMPRE);
        ligarPonte(c);
    }

    @AfterEach
    void fim() {
        ex.shutdownNow();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
    }

    Cluster cluster(String nome, Escrita w, Janela j) {
        var d = new ClusterService.Dados(nome, "prod", "", List.of(), List.of("deployments", "configmaps", "secrets"), List.of(), j,
                new Segredos(List.of("prod"), false), w);
        return svc.criar(ANA, ANA, d, SENHA).cluster();
    }

    /** Ponte de mentira: responde preparar e aplicar até o teste acabar. */
    void ligarPonte(Cluster cl) {
        svc.ponteViva(cl, 5, "1.1.1.1");
        ex.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                for (PonteHub.Pedido p : hub.aguardar(cl.id(), Duration.ofMillis(200))) {
                    recebidos.add(p);
                    PonteHub.Resposta r;
                    if (p.verbo().equals("preparar")) {
                        boolean secret = "secret".equals(p.params().get("acao"));
                        List<Map<String, Object>> linhas = secret
                                ? List.of(Map.of("t", "@", "x", "data"), Map.of("t", "-", "x", "  DB_PASSWORD: ••••", "extra", "16 B"), Map.of("t", "+", "x", "  DB_PASSWORD: ••••", "extra", "18 B"))
                                : List.of(Map.of("t", "@", "x", "spec"), Map.of("t", "-", "x", "replicas: 3"), Map.of("t", "+", "x", "replicas: 2"));
                        Map<String, Object> d = new HashMap<>(Map.of("hash", HASH, "resourceVersion", "100", "linhas", linhas, "caminhos", List.of("spec.replicas")));
                        if ("escalar".equals(p.params().get("acao"))) d.put("inverso", Map.of("acao", "escalar", "replicas", 3));
                        r = new PonteHub.Resposta(true, 200, d, null);
                    } else {
                        r = statusAplicar == 200 ? new PonteHub.Resposta(true, 200, Map.of("aplicado", true, "rollout", true), null)
                                : PonteHub.Resposta.erro(statusAplicar, "o recurso mudou desde a proposta (conflito)");
                    }
                    hub.responder(cl.id(), p.id(), r);
                }
            }
            return null;
        });
    }

    Proposta escalar(int n, String nome) {
        return escrita.propor(ANA, ANA, "painel", c.id(), "escalar", "prod", nome, Map.of("replicas", n));
    }

    Proposta segredo() {
        return escrita.propor(ANA, ANA, "painel", c.id(), "secret", "prod", "db", Map.of("chaves", Map.of("DB_PASSWORD", VALOR)));
    }

    EscritaService.Aprovacao painel(Proposta p, String senha) {
        return new EscritaService.Aprovacao("painel", p.hash(), p.clusterId(), senha, false);
    }

    static EscritaService.Aprovacao whats(String confirmacao) {
        return new EscritaService.Aprovacao("whatsapp", null, null, null, "parar".equals(confirmacao));
    }

    static HttpStatusDe status(Runnable r) {
        BusinessException e = assertThrows(BusinessException.class, r::run);
        return new HttpStatusDe(e.status().value(), e.getMessage());
    }

    record HttpStatusDe(int codigo, String msg) {}

    long aplicacoes() {
        return recebidos.stream().filter(p -> p.verbo().equals("aplicar")).count();
    }

    @Test
    void propostaNaoAplicaEAprovacaoEDeUsoUnico() {
        Proposta p = escalar(2, "api");
        assertEquals(0, aplicacoes());
        assertEquals("pendente", p.status());
        assertEquals(agora.plus(Duration.ofMinutes(5)), p.expiraEm());
        assertEquals(1, avisos.size());

        Proposta feita = escrita.aprovar(ANA, ANA, p.id(), painel(p, null));
        assertEquals("aplicada", feita.status());
        assertEquals("acompanhando", feita.rollout());
        PonteHub.Pedido pedido = recebidos.get(recebidos.size() - 1);
        assertEquals(HASH, pedido.params().get("hash"));
        assertEquals("100", pedido.params().get("resourceVersion"));
        assertEquals(409, status(() -> escrita.aprovar(ANA, ANA, p.id(), painel(p, null))).codigo(), "reutilizada");
        assertEquals(1, aplicacoes());

        escrita.rollout(c, Map.of("proposta", p.id(), "estado", "concluido", "detalhe", "2/2"));
        assertEquals("concluido", escrita.exigir(ANA, p.id()).rollout());
        Cluster outro = cluster("OUTRO", Escrita.DESLIGADA, Janela.SEMPRE);
        escrita.rollout(outro, Map.of("proposta", p.id(), "estado", "falhou"));
        assertEquals("concluido", escrita.exigir(ANA, p.id()).rollout(), "outra Ponte não altera");
    }

    @Test
    void expiradaOutroHashOutroClusterOuOutroDonoSaoRecusadas() {
        Proposta p = escalar(2, "api");
        assertEquals(409, status(() -> escrita.aprovar(ANA, ANA, p.id(), new EscritaService.Aprovacao("painel", "b".repeat(64), c.id(), null, false))).codigo());
        assertEquals(409, status(() -> escrita.aprovar(ANA, ANA, p.id(), new EscritaService.Aprovacao("painel", HASH, c.id() + 1, null, false))).codigo());
        assertEquals(404, status(() -> escrita.aprovar(BIA, BIA, p.id(), painel(p, null))).codigo());
        assertEquals(404, status(() -> escrita.recusar(BIA, BIA, p.id(), "painel")).codigo());
        assertEquals(404, status(() -> escrita.propor(BIA, BIA, "painel", c.id(), "reiniciar", "prod", "api", Map.of())).codigo());
        assertTrue(escrita.listar(BIA, false).isEmpty());
        agora = agora.plus(Duration.ofMinutes(5));
        assertEquals(410, status(() -> escrita.aprovar(ANA, ANA, p.id(), painel(p, null))).codigo());
        assertEquals("expirada", escrita.exigir(ANA, p.id()).status());
        assertFalse(escrita.guardado(p.id()), "valores saem da memória");
        assertEquals(0, aplicacoes());
    }

    @Test
    void resourceVersionDiferenteViraConflito() {
        Proposta p = escalar(2, "api");
        statusAplicar = 409;
        Proposta r = escrita.aprovar(ANA, ANA, p.id(), painel(p, null));
        assertEquals("conflito", r.status());
    }

    @Test
    void escritaForaDoNamespaceDaJanelaOuComAcaoDesligadaERecusada() {
        assertEquals(403, status(() -> escrita.propor(ANA, ANA, "painel", c.id(), "reiniciar", "hml", "api", Map.of())).codigo());
        assertEquals(403, status(() -> escrita.propor(ANA, ANA, "painel", c.id(), "reiniciar", "kube-system", "api", Map.of())).codigo());
        for (String acao : List.of("delete", "apply", "cordon", "drain", "exec"))
            assertEquals(403, status(() -> escrita.propor(ANA, ANA, "painel", c.id(), acao, "prod", "api", Map.of())).codigo(), acao);
        Cluster so = cluster("SO", new Escrita(true, List.of("prod"), List.of("reiniciar"), 5, 20), Janela.SEMPRE);
        assertEquals(403, status(() -> escrita.propor(ANA, ANA, "painel", so.id(), "escalar", "prod", "api", Map.of("replicas", 1))).codigo());
        Cluster off = cluster("OFF", Escrita.DESLIGADA, Janela.SEMPRE);
        assertEquals(403, status(() -> escrita.propor(ANA, ANA, "painel", off.id(), "reiniciar", "prod", "api", Map.of())).codigo());
        Cluster noite = cluster("NOITE", new Escrita(true, List.of("prod"), Escrita.GRUPOS, 5, 20), Janela.de(true, List.of(1), "20:00", "22:00", "America/Sao_Paulo"));
        assertEquals(423, status(() -> escrita.propor(ANA, ANA, "painel", noite.id(), "reiniciar", "prod", "api", Map.of())).codigo());
        assertTrue(recebidos.isEmpty());
        assertThrows(BusinessException.class, () -> cluster("SIS", new Escrita(true, List.of("kube-system"), Escrita.GRUPOS, 5, 20), Janela.SEMPRE));
    }

    @Test
    void janelaFechandoExpiraAsPendentes() {
        c = cluster("J", new Escrita(true, List.of("prod"), Escrita.GRUPOS, 5, 20), Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "12:01", "America/Sao_Paulo"));
        ligarPonte(c);
        Proposta p = escalar(2, "api");
        agora = agora.plus(Duration.ofMinutes(2));
        escrita.verificar();
        assertEquals("expirada", escrita.exigir(ANA, p.id()).status());
        assertFalse(escrita.guardado(p.id()));
        assertEquals(0, aplicacoes());
    }

    @Test
    void aplicacaoJaEntregueAtravessaOFechamentoDaJanela() throws Exception {
        Cluster x = cluster("H", Escrita.DESLIGADA, Janela.SEMPRE);
        svc.ponteViva(x, 1, "1.1.1.1");
        Future<PonteHub.Resposta> aplicar = ex.submit(() -> hub.chamar(x.id(), new PonteHub.Pedido("ap", "aplicar", "escrita", "prod", "api", Map.of()), Duration.ofSeconds(5)));
        assertEquals(1, hub.aguardar(x.id(), Duration.ofSeconds(3)).size());
        hub.fecharJanela(x.id());
        assertTrue(hub.aplicacaoPendente(x.id(), "ap"));
        assertTrue(hub.responder(x.id(), "ap", new PonteHub.Resposta(true, 200, null, null)));
        assertTrue(aplicar.get(3, TimeUnit.SECONDS).ok());
        assertFalse(hub.aplicacaoPendente(x.id(), "ap"));
    }

    @Test
    void maximoDeReplicasEConfirmacaoAoEscalarParaZero() {
        assertThrows(BusinessException.class, () -> escalar(6, "api"));
        Proposta p = escalar(0, "api");
        assertTrue(p.parar());
        assertThrows(BusinessException.class, () -> escrita.aprovar(ANA, ANA, p.id(), painel(p, null)));
        assertThrows(BusinessException.class, () -> escrita.aprovar(ANA, ANA, p.id(), whats("")));
        assertEquals(0, aplicacoes());
        assertEquals("aplicada", escrita.aprovar(ANA, ANA, p.id(), whats("parar")).status());
    }

    @Test
    void umaPendentePorRecursoELimitePorHora() {
        c = cluster("L", new Escrita(true, List.of("prod"), Escrita.GRUPOS, 5, 2), Janela.SEMPRE);
        ligarPonte(c);
        Proposta a = escalar(2, "a");
        assertEquals(409, status(() -> escalar(1, "a")).codigo());
        escrita.aprovar(ANA, ANA, a.id(), painel(a, null));
        Proposta b = escalar(2, "b");
        escrita.aprovar(ANA, ANA, b.id(), painel(b, null));
        Proposta d = escalar(2, "d");
        assertEquals(429, status(() -> escrita.aprovar(ANA, ANA, d.id(), painel(d, null))).codigo());
        assertEquals(2, aplicacoes());
    }

    @Test
    void secretPedeSenhaNaoVaiPeloWhatsAppNemFicaGravado() {
        Proposta p = segredo();
        assertTrue(avisos.isEmpty(), "Secret não é avisado para aprovar fora do painel");
        assertEquals(403, status(() -> escrita.aprovar(ANA, ANA, p.id(), whats(""))).codigo());
        assertEquals(403, status(() -> escrita.aprovar(ANA, ANA, p.id(), painel(p, "errada"))).codigo());
        assertEquals(403, status(() -> escrita.aprovar(ANA, ANA, p.id(), painel(p, null))).codigo());
        assertEquals(0, aplicacoes());
        Proposta r = escrita.aprovar(ANA, ANA, p.id(), painel(p, SENHA));
        assertEquals("aplicada", r.status());
        assertFalse(escrita.guardado(p.id()));
        assertThrows(BusinessException.class, () -> escrita.desfazer(ANA, ANA, p.id()));

        StringBuilder tudo = new StringBuilder(String.join("\n", store.auditoria)).append(propostas.dados.values());
        for (ILoggingEvent e : logs.list) tudo.append(e.getFormattedMessage()).append('\n');
        recebidos.forEach(x -> tudo.append(x));
        assertFalse(tudo.toString().contains(VALOR));
        assertFalse(tudo.toString().contains(SENHA));
    }

    @Test
    void diffDeSecretSemMascaraERecusado() {
        assertThrows(BusinessException.class, () -> EscritaService.limpar(List.of(Map.of("t", "+", "x", "  DB_PASSWORD: abc")), true));
    }

    @Test
    void desfazerCriaNovaPropostaEValorSensivelDoChatERecusado() {
        Proposta p = escalar(2, "api");
        escrita.aprovar(ANA, ANA, p.id(), painel(p, null));
        Proposta volta = escrita.desfazer(ANA, ANA, p.id());
        assertEquals("pendente", volta.status());
        assertEquals(p.id(), volta.desfazId());
        assertEquals(1, aplicacoes(), "nada volta sozinho");
        assertThrows(BusinessException.class, () -> escrita.propor(ANA, ANA, "chat", c.id(), "env", "prod", "w",
                Map.of("container", "a", "mudancas", List.of(Map.of("nome", "API_TOKEN", "valor", "abc123456")))));
    }

    @Test
    void ferramentasDoChatSoPropoemENaoHaDeSecret() {
        UsuarioService usuarios = mock(UsuarioService.class);
        when(usuarios.isAdmin(ANA)).thenReturn(true);
        K8sProporSkills k = new K8sProporSkills();
        List<InternalSkill> skills = List.of(k.k8sProporReiniciarSkill(escrita, svc, usuarios), k.k8sProporEscalarSkill(escrita, svc, usuarios),
                k.k8sProporRollbackSkill(escrita, svc, usuarios), k.k8sProporPausarSkill(escrita, svc, usuarios), k.k8sProporImagemSkill(escrita, svc, usuarios),
                k.k8sProporEnvSkill(escrita, svc, usuarios), k.k8sProporResourcesSkill(escrita, svc, usuarios), k.k8sProporConfigMapSkill(escrita, svc, usuarios));
        for (InternalSkill s : skills) {
            assertTrue(s.name().startsWith("k8s_propor_"));
            assertFalse(s.name().contains("secret"));
        }
        InternalSkill.Context ctx = new InternalSkill.Context("web:1", "web");
        String r = Atual.como(ANA, () -> skills.get(1).run(Map.of("namespace", "prod", "nome", "api", "replicas", 2), ctx));
        assertTrue(r.contains("NADA foi aplicado") && r.contains("/aprovar-acao"));
        assertEquals(0, aplicacoes());
        assertThrows(BusinessException.class, () -> Atual.como(BIA, () -> skills.get(0).run(Map.of("namespace", "prod", "nome", "api"), ctx)));
        assertThrows(BusinessException.class, () -> escrita.propor(ANA, ANA, "chat", c.id(), "secret", "prod", "db", Map.of("chaves", Map.of("A", "b"))));

        // com mais de um cluster, para escrever não vale nem o padrão: pergunta qual
        cluster("GT", Escrita.DESLIGADA, Janela.SEMPRE);
        svc.definirPadrao(ANA, ANA, c.id());
        BusinessException e = assertThrows(BusinessException.class, () -> Atual.como(ANA, () -> skills.get(0).run(Map.of("namespace", "prod", "nome", "z"), ctx)));
        assertTrue(e.getMessage().startsWith("Em qual cluster?"));

        AcaoExterna acao = k.k8sAcaoExterna(escrita, usuarios);
        long id = propostas.seq;
        assertTrue(Atual.como(ANA, () -> acao.tem(id)));
        assertFalse(Atual.como(BIA, () -> acao.tem(id)));
        assertTrue(Atual.como(ANA, () -> acao.aprovar(id, "")).startsWith("✅"));
    }

    @Test
    void mudarPermissoesDeEscritaPedeSenha() {
        var d = new ClusterService.Dados("GAC", "prod", "", List.of(), List.of("deployments"), List.of(), Janela.SEMPRE, Segredos.NENHUM, Escrita.DESLIGADA);
        Cluster limpo = svc.criar(ANA, ANA, new ClusterService.Dados("X", "dev", "", List.of(), List.of("deployments"), List.of())).cluster();
        var liga = new ClusterService.Dados("X", "dev", "", d.namespaces(), d.tipos(), d.ips(), Janela.SEMPRE, Segredos.NENHUM,
                new Escrita(true, List.of("teste"), Escrita.GRUPOS_PADRAO, 10, 20));
        assertEquals(403, status(() -> svc.editar(ANA, ANA, limpo.id(), liga, "errada")).codigo());
        assertTrue(svc.editar(ANA, ANA, limpo.id(), liga, SENHA).escrita().ligada());
        assertFalse(Escrita.DESLIGADA.acoes().contains("secret"));
    }
}
