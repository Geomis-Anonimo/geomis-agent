package com.geomis.k8s;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.geomis.common.BusinessException;
import com.geomis.tools.InternalSkill;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Fase 2 do módulo DevOps: Secrets (listar e revelar), janela de conexão e ferramentas do chat. */
class DevopsFase2Test {
    static final String ANA = "ana@x.com";
    static final String SENHA = "senha-certa-123";
    static final String VALOR = "Xk9#mQ2vLr8$tZ4n-VALOR-SECRETO";

    MemoriaClusterStore store;
    PonteHub hub;
    ClusterService svc;
    Instant agora = Instant.parse("2026-01-05T15:00:00Z"); // segunda, 12h em São Paulo
    ListAppender<ILoggingEvent> logs;
    ExecutorService ex = Executors.newCachedThreadPool();

    @BeforeEach
    void init() {
        store = new MemoriaClusterStore();
        hub = new PonteHub();
        hub.relogio(() -> agora);
        svc = new ClusterService(store, hub, (email, senha) -> SENHA.equals(senha));
        svc.relogio(() -> agora);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    }

    @AfterEach
    void fim() {
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
        ex.shutdownNow();
    }

    Cluster cluster(boolean revelar, Janela janela) {
        var d = new ClusterService.Dados("GAC", "prod", "", List.of(), List.of("pods", "secrets", "configmaps"), List.of(), janela,
                new Segredos(List.of("prod", "hml"), revelar));
        Cluster c = svc.criar(ANA, ANA, d, SENHA).cluster();
        svc.ponteViva(c, 5, "1.1.1.1");
        return c;
    }

    /** Uma "Ponte" de mentira que responde ao próximo pedido; devolve o pedido que recebeu. */
    Future<PonteHub.Pedido> ponteResponde(Cluster c, Map<String, Object> dados) {
        return ex.submit(() -> {
            var pedidos = hub.aguardar(c.id(), Duration.ofSeconds(3));
            PonteHub.Pedido p = pedidos.get(0);
            hub.responder(c.id(), p.id(), new PonteHub.Resposta(true, 200, dados, null));
            return p;
        });
    }

    String tudoQueFoiGravado() {
        StringBuilder sb = new StringBuilder(String.join("\n", store.auditoria)).append('\n');
        for (ILoggingEvent e : logs.list) sb.append(e.getFormattedMessage()).append('\n');
        return sb.toString();
    }

    // ---------- revelar ----------

    @Test
    void reveladoComSenhaCertaSemGravarOValorEmLugarNenhum() throws Exception {
        Cluster c = cluster(true, Janela.SEMPRE);
        var f = ponteResponde(c, Map.of("valor", VALOR, "bytes", 30));
        var r = svc.revelarSecret(c, ANA, SENHA, "prod", "db-credentials", "DB_PASSWORD");
        assertEquals(VALOR, r.valor());
        PonteHub.Pedido p = f.get(3, TimeUnit.SECONDS);
        assertEquals("secrets/valor", p.tipo());
        assertEquals("DB_PASSWORD", p.params().get("chave"));
        assertFalse(r.toString().contains(VALOR), "toString nunca mostra o valor");
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("revelar_secret") && l.contains("prod/db-credentials#DB_PASSWORD") && l.contains(ANA)));
        String gravado = tudoQueFoiGravado();
        assertFalse(gravado.contains(VALOR), "valor nunca em log nem auditoria");
        assertFalse(gravado.contains(SENHA), "senha nunca em log nem auditoria");
    }

    @Test
    void senhaErradaRecusaENaoChegaNaPonte() throws Exception {
        Cluster c = cluster(true, Janela.SEMPRE);
        var e = assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, "errada", "prod", "db", "K"));
        assertEquals(403, e.status().value());
        assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, null, "prod", "db", "K"));
        assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, "", "prod", "db", "K"));
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("revelar_negado")));
        assertTrue(store.auditoria.stream().noneMatch(l -> l.contains("revelar_secret")));
        assertTrue(hub.aguardar(c.id(), Duration.ofMillis(100)).isEmpty(), "nada foi enviado à Ponte");
    }

    @Test
    void revelacaoDesligadaRecusa() {
        Cluster c = cluster(false, Janela.SEMPRE);
        var e = assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "prod", "db", "K"));
        assertEquals(403, e.status().value());
        assertTrue(e.getMessage().contains("desligado"));
        assertThrows(BusinessException.class, () -> svc.revelarEnv(c, ANA, SENHA, "pods", "prod", "p", "app", "X"));
    }

    @Test
    void namespaceForaDaListaDeSecretsRecusa() {
        Cluster c = cluster(true, Janela.SEMPRE);
        var e = assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "outro-ns", "db", "K"));
        assertEquals(403, e.status().value());
        assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "secrets", "outro-ns", "db"));
        assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "kube-system", "db", "K"));
    }

    @Test
    void chaveENomeInvalidosRecusados() {
        Cluster c = cluster(true, Janela.SEMPRE);
        for (String chave : List.of("../x", "a b", "", "a/b"))
            assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "prod", "db", chave), chave);
        assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "prod", "../db", "K"));
    }

    @Test
    void limiteDeTaxaDeRevelacoes() throws Exception {
        Cluster c = cluster(true, Janela.SEMPRE);
        for (int i = 0; i < ClusterService.REVELAR_POR_MINUTO; i++) {
            ponteResponde(c, Map.of("valor", "v" + i, "bytes", 2));
            assertEquals("v" + i, svc.revelarSecret(c, ANA, SENHA, "prod", "db", "K").valor());
        }
        var e = assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "prod", "db", "K"));
        assertEquals(429, e.status().value());
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("revelar_limite")));
        agora = agora.plusSeconds(61);
        ponteResponde(c, Map.of("valor", "depois", "bytes", 6));
        svc.ponteViva(c, 1, null);
        assertEquals("depois", svc.revelarSecret(c, ANA, SENHA, "prod", "db", "K").valor(), "passado o minuto, volta a valer");
    }

    @Test
    void senhaErradaTambemConsomeATaxaParaNaoDarParaAdivinhar() {
        Cluster c = cluster(true, Janela.SEMPRE);
        for (int i = 0; i < ClusterService.REVELAR_POR_MINUTO; i++)
            assertEquals(403, assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, "x", "prod", "db", "K")).status().value());
        assertEquals(429, assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, "x", "prod", "db", "K")).status().value());
    }

    @Test
    void revelarEnvDeDeploymentUsaAsMesmasTravas() throws Exception {
        Cluster c = cluster(true, Janela.SEMPRE);
        assertThrows(BusinessException.class, () -> svc.revelarEnv(c, ANA, "errada", "deployments", "prod", "api", "app", "TOKEN"));
        assertThrows(BusinessException.class, () -> svc.revelarEnv(c, ANA, SENHA, "secrets", "prod", "api", "app", "TOKEN"), "só pods e deployments");
        var f = ponteResponde(c, Map.of("valor", VALOR, "bytes", 30));
        // deployments não está na lista de tipos deste cluster de teste: recusa antes de falar com a Ponte
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.revelarEnv(c, ANA, SENHA, "deployments", "prod", "api", "app", "TOKEN")).status().value());
        var r = svc.revelarEnv(c, ANA, SENHA, "pods", "prod", "p1", "app", "TOKEN");
        assertEquals(VALOR, r.valor());
        assertEquals("env/valor", f.get(3, TimeUnit.SECONDS).tipo());
        assertFalse(tudoQueFoiGravado().contains(VALOR));
    }

    // ---------- listas, detalhe e foto ----------

    @Test
    void fotoDeSecretsNaoCarregaValorEFiltraNamespace() {
        Cluster c = cluster(true, Janela.SEMPRE);
        Map<String, Object> ok = new LinkedHashMap<>(Map.of("nome", "db", "namespace", "prod", "tipoSecret", "Opaque", "chaves", 2, "chavesLista", "A (3 B), B (4 B)"));
        ok.put("valor", VALOR);
        ok.put("data", Map.of("A", "c2VncmVkbw=="));
        Map<String, Object> fora = Map.of("nome", "x", "namespace", "outro", "tipoSecret", "Opaque");
        assertEquals(1, svc.receberFoto(c, "secrets", List.of(ok, fora)));
        var itens = svc.foto(c, "secrets").orElseThrow().itens();
        assertEquals(1, itens.size());
        assertFalse(itens.get(0).containsKey("valor"));
        assertFalse(itens.get(0).containsKey("data"));
        assertFalse(itens.toString().contains(VALOR));
    }

    @Test
    void detalheDeSecretNuncaTraValoresMesmoSeAPonteMandar() throws Exception {
        Cluster c = cluster(true, Janela.SEMPRE);
        Map<String, Object> bruto = Map.of("metadata", Map.of("name", "db", "annotations", Map.of("kubectl.kubernetes.io/last-applied-configuration", "{senha}")),
                "type", "Opaque",
                "data", Map.of("DB_PASSWORD", VALOR, "DB_HOST", "•••• (18 B)"));
        var f = ponteResponde(c, bruto);
        Object o = svc.detalhe(c, ANA, "painel", "secrets", "prod", "db");
        f.get(3, TimeUnit.SECONDS);
        String s = String.valueOf(o);
        assertFalse(s.contains(VALOR));
        assertFalse(s.contains("last-applied"));
        assertTrue(s.contains("DB_PASSWORD=••••"));
        assertTrue(s.contains("DB_HOST=•••• (18 B)"), "o tamanho que a Ponte mandou é mantido");
    }

    @Test
    void configMapMostraValoresMasMascaraSegredos() throws Exception {
        Cluster c = cluster(false, Janela.SEMPRE);
        Map<String, Object> bruto = Map.of("metadata", Map.of("name", "cfg"), "data", Map.of(
                "LOG_LEVEL", "info",
                "DB_PASSWORD", "hunter2",
                "app.properties", "url=postgres://user:senha123@db:5432/x\nname=ok",
                "ConnectionString", "Server=a;Password=abc123"));
        ponteResponde(c, bruto);
        String s = String.valueOf(svc.detalhe(c, ANA, "painel", "configmaps", "prod", "cfg"));
        assertTrue(s.contains("LOG_LEVEL=info"));
        assertFalse(s.contains("hunter2"));
        assertFalse(s.contains("senha123"));
        assertFalse(s.contains("abc123"));
        assertTrue(s.contains("name=ok"));
    }

    @Test
    void envComValorQueParecesegredoEMascarada() {
        Map<String, Object> pod = Map.of("spec", Map.of("containers", List.of(Map.of("name", "app", "env", List.of(
                Map.of("name", "DATABASE_URL", "value", "postgres://u:senha123@h/db"),
                Map.of("name", "REGIAO", "value", "sa-east-1"))))));
        String s = String.valueOf(MascaraSegredos.mascararObjeto(pod));
        assertFalse(s.contains("senha123"));
        assertTrue(s.contains("sa-east-1"));
    }

    // ---------- janela ----------

    @Test
    void foraDaJanelaGeomisRecusaTudoMesmoComTokenValido() {
        Janela j = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "America/Sao_Paulo");
        Cluster c = cluster(true, j);
        agora = Instant.parse("2026-01-06T02:00:00Z"); // 23h em São Paulo
        assertTrue(svc.autenticarPonte("lixo", null).isEmpty());
        var e = assertThrows(BusinessException.class, () -> svc.exigirJanela(c));
        assertEquals(423, e.status().value());
        assertTrue(e.getMessage().contains("fora da janela, volta às 06:00"), e.getMessage());
        assertEquals(423, assertThrows(BusinessException.class, () -> svc.detalhe(c, ANA, "painel", "pods", "prod", "p")).status().value());
        assertEquals(423, assertThrows(BusinessException.class, () -> svc.logs(c, ANA, "painel", "prod", "p", null, 10)).status().value());
        assertEquals(423, assertThrows(BusinessException.class, () -> svc.revelarSecret(c, ANA, SENHA, "prod", "db", "K")).status().value());
        assertTrue(svc.foto(c, "pods").isEmpty());
        assertFalse(svc.visao(c).temDados());
    }

    @Test
    void pontecontrollerRecusaForaDaJanelaComTokenValidoEAceitaDentro() {
        Janela j = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "America/Sao_Paulo");
        var criado = svc.criar(ANA, ANA, new ClusterService.Dados("GAC", "prod", "", List.of(), List.of("pods"), List.of(), j, Segredos.NENHUM), SENHA);
        var ctl = new PonteController(svc, hub, new EscritaService(svc, store, new MemoriaPropostaStore(), hub, (e, s) -> false, p -> {}));
        var ok = ctl.conectar(criado.token(), "1.1.1.1", Map.of("pingMs", 5));
        assertEquals("GAC", ok.get("cluster"));
        assertTrue(((Map<?, ?>) ok.get("politica")).containsKey("secretsNamespaces"));
        agora = Instant.parse("2026-01-06T02:00:00Z"); // 23h em São Paulo
        for (Runnable r : List.<Runnable>of(
                () -> ctl.conectar(criado.token(), "1.1.1.1", Map.of()),
                () -> { try { ctl.poll(criado.token(), "1.1.1.1", Map.of()); } catch (InterruptedException e) { throw new RuntimeException(e); } },
                () -> ctl.resposta(criado.token(), "1.1.1.1", Map.of("id", "x", "ok", true)),
                () -> ctl.foto(criado.token(), "1.1.1.1", Map.of("tipo", "pods", "itens", List.of())))) {
            var e = assertThrows(BusinessException.class, r::run);
            assertEquals(423, e.status().value());
            assertTrue(e.getMessage().contains("volta às 06:00"), e.getMessage());
        }
        // token inválido continua sendo 401 (não revela a janela)
        assertEquals(401, assertThrows(BusinessException.class, () -> ctl.conectar("geo_pt_" + "0".repeat(64), "1.1.1.1", Map.of())).status().value());
    }

    @Test
    void agendadorAuditaAberturaEFechamentoEDerrubaAPonte() {
        Janela j = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "America/Sao_Paulo");
        Cluster c = cluster(false, j);
        svc.receberFoto(c, "pods", List.of(Map.of("nome", "a", "namespace", "prod", "estado", "Rodando")));
        svc.verificarJanelas(); // primeira vez: só memoriza
        assertTrue(store.auditoria.stream().noneMatch(l -> l.contains("janela_aberta") || l.contains("janela_fechada")));
        agora = Instant.parse("2026-01-06T01:30:00Z"); // 22:30 em SP: fechou
        svc.verificarJanelas();
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("janela_fechada") && l.contains("06:00")));
        assertFalse(hub.estado(c.id()).conectada(), "a conexão da Ponte foi derrubada");
        assertTrue(hub.foto(c.id(), "pods").isEmpty(), "fotos descartadas");
        assertTrue(svc.retrato(c).isPresent(), "fica o último retrato (hora e contagens)");
        assertEquals(1, svc.retrato(c).orElseThrow().pods());
        svc.verificarJanelas();
        assertEquals(1, store.auditoria.stream().filter(l -> l.contains("janela_fechada")).count(), "audita só a mudança");
        agora = Instant.parse("2026-01-06T09:30:00Z"); // 06:30 em SP: abriu
        svc.verificarJanelas();
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("janela_aberta")));
    }

    @Test
    void mudarAJanelaOuAsPermissoesDeSecretsPedeSenha() {
        Cluster c = cluster(false, Janela.SEMPRE);
        var comJanela = new ClusterService.Dados("GAC", "prod", "", List.of(), List.of("pods"), List.of(),
                Janela.de(true, List.of(1, 2, 3), "08:00", "18:00", null), Segredos.NENHUM);
        assertEquals(403, assertThrows(BusinessException.class, () -> svc.editar(ANA, ANA, c.id(), comJanela, "errada")).status().value());
        assertThrows(BusinessException.class, () -> svc.editar(ANA, ANA, c.id(), comJanela, null));
        assertDoesNotThrow(() -> svc.editar(ANA, ANA, c.id(), comJanela, SENHA));
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("janela_alterada")));
        // mudança que não é sensível não pede senha
        var soNome = new ClusterService.Dados("GAC2", "prod", "", List.of(), List.of("pods"), List.of(), comJanela.janela(), Segredos.NENHUM);
        assertDoesNotThrow(() -> svc.editar(ANA, ANA, c.id(), soNome));
        // ligar a revelação pede senha
        var revelar = new ClusterService.Dados("GAC2", "prod", "", List.of(), List.of("pods", "secrets"), List.of(), comJanela.janela(), new Segredos(List.of("prod"), true));
        assertThrows(BusinessException.class, () -> svc.editar(ANA, ANA, c.id(), revelar));
        assertDoesNotThrow(() -> svc.editar(ANA, ANA, c.id(), revelar, SENHA));
        assertTrue(store.auditoria.stream().anyMatch(l -> l.contains("secrets_permissao")));
        assertTrue(tudoQueFoiGravado().indexOf(SENHA) < 0);
    }

    @Test
    void secretsPorNamespaceEDesligadosPorPadrao() {
        var padrao = svc.criar(ANA, ANA, new ClusterService.Dados("A", "prod", "", List.of(), List.of(), List.of())).cluster();
        assertFalse(padrao.tipos().contains("secrets"));
        assertFalse(padrao.segredos().revelar());
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("B", "prod", "", List.of(), List.of("secrets"), List.of(),
                Janela.SEMPRE, Segredos.NENHUM), SENHA), "listar Secrets exige namespaces");
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("C", "prod", "", List.of(), List.of("pods"), List.of(),
                Janela.SEMPRE, new Segredos(List.of(), true)), SENHA), "revelar exige listar");
        assertThrows(BusinessException.class, () -> svc.criar(ANA, ANA, new ClusterService.Dados("D", "prod", "", List.of("prod"), List.of("secrets"), List.of(),
                Janela.SEMPRE, new Segredos(List.of("hml"), false)), SENHA), "namespace de Secrets precisa estar na lista do cluster");
    }

    // ---------- visão geral e ligações ----------

    @Test
    void visaoGeralTemOsNovosAlertas() {
        Map<String, PonteHub.Foto> f = new HashMap<>();
        f.put("jobs", new PonteHub.Foto(List.of(Map.of("nome", "j", "namespace", "prod", "alerta", "Job falhado")), agora));
        f.put("cronjobs", new PonteHub.Foto(List.of(Map.of("nome", "c", "namespace", "prod", "alerta", "CronJob suspenso")), agora));
        f.put("pvcs", new PonteHub.Foto(List.of(Map.of("nome", "v", "namespace", "prod", "alerta", "PVC pendente")), agora));
        f.put("statefulsets", new PonteHub.Foto(List.of(Map.of("nome", "s", "namespace", "prod", "alerta", "Incompleto")), agora));
        f.put("daemonsets", new PonteHub.Foto(List.of(Map.of("nome", "d", "namespace", "prod", "alerta", "Incompleto")), agora));
        f.put("ingresses", new PonteHub.Foto(List.of(Map.of("nome", "i", "namespace", "prod", "alerta", "Sem backend")), agora));
        f.put("pods", new PonteHub.Foto(List.of(Map.of("nome", "p", "namespace", "prod", "estado", "Rodando")), agora));
        var r = VisaoGeral.calcular(t -> Optional.ofNullable(f.get(t)));
        assertEquals(6, r.alertas());
        assertEquals(6, r.alertasLista().size());
    }

    @Test
    void ligacoesEntreRecursos() {
        Map<String, PonteHub.Foto> f = new HashMap<>();
        f.put("services", new PonteHub.Foto(List.of(Map.of("nome", "api", "namespace", "prod", "selector", "app=api")), agora));
        f.put("pods", new PonteHub.Foto(List.of(
                Map.of("nome", "api-1", "namespace", "prod", "labels", "app=api,v=1", "dono", "Deployment/api", "pvcs", "dados", "usaSecrets", "db-credentials"),
                Map.of("nome", "web-1", "namespace", "prod", "labels", "app=web"),
                Map.of("nome", "api-x", "namespace", "hml", "labels", "app=api")), agora));
        f.put("deployments", new PonteHub.Foto(List.of(Map.of("nome", "api", "namespace", "prod", "usaSecrets", "db-credentials,outro")), agora));
        f.put("ingresses", new PonteHub.Foto(List.of(Map.of("nome", "ing", "namespace", "prod", "servicos", "api")), agora));
        java.util.function.Function<String, Optional<PonteHub.Foto>> fn = t -> Optional.ofNullable(f.get(t));
        assertEquals(List.of(new Ligacoes.Alvo("pods", "prod", "api-1")), Ligacoes.calcular(fn, "services", "prod", "api").get(0).itens());
        assertEquals(List.of(new Ligacoes.Alvo("services", "prod", "api")), Ligacoes.calcular(fn, "ingresses", "prod", "ing").get(0).itens());
        assertEquals(List.of(new Ligacoes.Alvo("pods", "prod", "api-1")), Ligacoes.calcular(fn, "pvcs", "prod", "dados").get(0).itens());
        var pod = Ligacoes.calcular(fn, "pods", "prod", "api-1");
        assertEquals("deployments", pod.get(0).itens().get(0).tipo());
        var usado = Ligacoes.calcular(fn, "secrets", "prod", "db-credentials");
        assertEquals(2, usado.size(), "deployments e pods");
        assertTrue(Ligacoes.calcular(fn, "secrets", "hml", "db-credentials").isEmpty(), "outro namespace não entra");
    }

    // ---------- chat ----------

    @Test
    void nenhumaFerramentaDoChatRevelaValor() throws Exception {
        UsuarioService usuarios = mock(UsuarioService.class);
        when(usuarios.isAdmin(ANA)).thenReturn(true);
        K8sSkills skills = new K8sSkills();
        List<InternalSkill> todas = new ArrayList<>();
        for (Method m : K8sSkills.class.getDeclaredMethods()) {
            if (m.getReturnType() != InternalSkill.class || !m.isAnnotationPresent(org.springframework.context.annotation.Bean.class)) continue;
            m.setAccessible(true);
            todas.add((InternalSkill) m.invoke(skills, svc, usuarios));
        }
        Set<String> nomes = new TreeSet<>();
        todas.forEach(s -> nomes.add(s.name()));
        assertTrue(nomes.containsAll(List.of("k8s_listar_statefulsets", "k8s_listar_daemonsets", "k8s_listar_jobs", "k8s_listar_cronjobs",
                "k8s_listar_configmaps", "k8s_listar_secrets", "k8s_listar_services", "k8s_listar_ingresses", "k8s_listar_pvcs")), nomes.toString());
        for (String n : nomes) {
            assertFalse(n.contains("revel") || n.contains("valor") || n.contains("mostrar") || n.contains("ver_secret") || n.contains("get_secret"), n);
        }
        for (InternalSkill s : todas) {
            String schema = String.valueOf(s.inputSchema());
            assertFalse(schema.contains("senha") || schema.contains("chave_valor"), s.name());
        }

        // Secrets no chat: só nomes, tipos, chaves e tamanhos, mesmo que a Ponte (bugada) tentasse mandar valor
        Cluster c = cluster(true, Janela.SEMPRE);
        Map<String, Object> item = new LinkedHashMap<>(Map.of("nome", "db-credentials", "namespace", "prod", "tipoSecret", "Opaque", "estado", "Opaque",
                "chaves", 2, "chavesLista", "DB_HOST (18 B), DB_PASSWORD (16 B)"));
        item.put("valor", VALOR);
        item.put("data", Map.of("DB_PASSWORD", VALOR));
        svc.receberFoto(c, "secrets", List.of(item));
        InternalSkill listar = todas.stream().filter(s -> s.name().equals("k8s_listar_secrets")).findFirst().orElseThrow();
        String out = Atual.como(ANA, () -> listar.run(Map.of("cluster", "GAC"), new InternalSkill.Context("c", "web")));
        assertTrue(out.contains("db-credentials") && out.contains("DB_PASSWORD (16 B)"), out);
        assertFalse(out.contains(VALOR));
        // as outras ferramentas também nunca devolvem o valor
        for (InternalSkill s : todas) {
            if (s.name().equals("k8s_listar_clusters")) continue;
            String r;
            try { r = Atual.como(ANA, () -> s.run(Map.of("cluster", "GAC", "namespace", "prod", "nome", "db-credentials"), new InternalSkill.Context("c", "web"))); }
            catch (BusinessException e) { r = e.getMessage(); }
            assertFalse(r.contains(VALOR), s.name());
        }
    }

    @Test
    void chatForaDaJanelaDizQuandoVolta() {
        UsuarioService usuarios = mock(UsuarioService.class);
        when(usuarios.isAdmin(ANA)).thenReturn(true);
        Janela j = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "America/Sao_Paulo");
        Cluster c = cluster(false, j);
        agora = Instant.parse("2026-01-06T02:00:00Z");
        String r = Atual.como(ANA, () -> K8sSkills.listar(svc, c, "pods", null, null, null, ANA));
        assertTrue(r.contains("fora da janela, volta às 06:00"), r);
    }

    @Test
    void chatNaoListaTipoNaoLiberado() {
        Cluster c = svc.criar(ANA, ANA, new ClusterService.Dados("X", "prod", "", List.of(), List.of("pods"), List.of())).cluster();
        String r = K8sSkills.listar(svc, c, "secrets", null, null, null, ANA);
        assertTrue(r.contains("não está liberado"), r);
    }

    @Test
    void avisoDeAcessoAMaisSecretsDoQueOLiberado() {
        Cluster c = cluster(false, Janela.SEMPRE);
        assertNull(svc.avisoSecrets(c));
        svc.acessoSecrets(c, Map.of("global", true, "namespaces", List.of()));
        assertTrue(svc.avisoSecrets(c).contains("todos os namespaces"));
        svc.acessoSecrets(c, Map.of("global", false, "namespaces", List.of("kube-system", "../ruim")));
        assertTrue(svc.avisoSecrets(c).contains("kube-system"));
        assertFalse(svc.avisoSecrets(c).contains("ruim"));
    }
}
