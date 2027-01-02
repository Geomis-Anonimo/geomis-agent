package com.geomis.usuarios;

import com.geomis.agent.AgentConversation;
import com.geomis.agent.ConversationService;
import com.geomis.agent.ModeloService;
import com.geomis.auth.AuthSession;
import com.geomis.auth.AuthSessionRepository;
import com.geomis.auth.CaptchaVerifier;
import com.geomis.auth.LoginMailer;
import com.geomis.auth.LoginService;
import com.geomis.auth.SenhaService;
import com.geomis.common.BusinessException;
import com.geomis.lembretes.LembreteRepository;
import com.geomis.segredos.CofreDeSegredos;
import com.geomis.settings.SettingsService;
import com.geomis.tools.ToolCatalog;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Backend inteiro num Postgres de verdade (REGRAS.md 19): banco no estado de antes do multiusuário (V11)
 * com dados, depois a V12/V13 sobem com o Spring; confere que os dados viraram do admin e que um usuário
 * não enxerga nem altera o que é do outro. Sem Docker, o teste é pulado.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MultiusuarioIntegracaoTest {
    static final String ADMIN = "admin@teste.com";
    static final String ANA = "ana@teste.com";
    static final String SERVICE = "servico-0123456789abcdef0123456789abcdef";

    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            antesDoMultiusuario();
        }
    }

    /** Banco em V11 com dados de um dono só, como na produção antes desta versão. */
    static void antesDoMultiusuario() {
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .locations("classpath:db/migration").target("11").load().migrate();
        try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = c.createStatement()) {
            st.execute("INSERT INTO app_setting (setting_key, setting_value) VALUES ('agent_group_jid', '123@g.us')");
            st.execute("INSERT INTO lembrete (titulo, rec_tipo, rec_hora) VALUES ('Antigo', 'DIARIA', '09:00')");
            st.execute("INSERT INTO squad (slug, nome) VALUES ('geral', 'Geral')");
            st.execute("INSERT INTO doc_node (path, is_folder) VALUES ('Empresa', true)");
            st.execute("INSERT INTO tool_permission (tool_key, permission) VALUES ('geomis__antiga', 'allow')"); // a sincronização das skills apaga (não existe mais)
            st.execute("INSERT INTO agent_conversation (conversation_id, provider, model_alias) VALUES ('123@g.us', 'claude', 'sonnet')");
            st.execute("INSERT INTO conversation_message (conversation_id, role, content) VALUES ('123@g.us', 'user', 'oi')");
            st.execute("INSERT INTO conversation_message (conversation_id, role, content) VALUES ('123@g.us', 'assistant', 'olá')");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
        r.add("geomis.allowed-emails", () -> ADMIN);
        r.add("geomis.jwt-secret", () -> "jwt-0123456789abcdef0123456789abcdef");
        r.add("geomis.otp-secret", () -> "otp-0123456789abcdef0123456789abcdef");
        r.add("geomis.service-token", () -> SERVICE);
        r.add("geomis.internal-token", () -> "interno-0123456789abcdef0123456789abcdef");
        r.add("geomis.agent-token", () -> "agente-0123456789abcdef0123456789abcdef");
        r.add("geomis.mcp-encryption-key", () -> "a".repeat(64));
        r.add("geomis.mail-from", () -> "geomis@teste.com");
        r.add("geomis.evolution.api-key", () -> "evolution-0123456789abcdef0123456789abcdef");
        r.add("geomis.evolution.webhook-secret", () -> "webhook-0123456789abcdef0123456789abcdef");
        r.add("geomis.evolution.url", () -> "http://127.0.0.1:9");
        r.add("geomis.agent-url", () -> "http://127.0.0.1:9");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired SettingsService settings;
    @Autowired LembreteRepository lembretes;
    @Autowired ConversationService conversas;
    @Autowired List<com.geomis.command.Command> comandos;
    @Autowired UsuarioService usuarios;
    @Autowired ModeloService modelos;
    @Autowired ToolCatalog catalogo;
    @Autowired com.geomis.sites.SiteService sites;
    @Autowired com.geomis.evolucao.ReferenciasSites referencias;
    @Autowired AuthSessionRepository sessoes;
    @Autowired JwtEncoder jwt;
    @Autowired CofreDeSegredos cofre;
    @Autowired SenhaService senhas;
    @Autowired LoginService login;
    @Autowired com.geomis.notify.CaixaNotificacoes caixa;
    @MockitoSpyBean LoginMailer mailer;
    @MockitoSpyBean CaptchaVerifier captcha;

    /** Os testes usam tokens prontos: a troca obrigatória da senha inicial só vale no teste dela. */
    @BeforeEach
    void senhasJaTrocadas() {
        jdbc.update("UPDATE user_password SET trocar = false");
    }
    @LocalServerPort int port;

    @Test
    void dadosAntigosViramDoAdmin() {
        for (String t : V13__dono_dos_dados_existentes.TABELAS) {
            Integer semDono = jdbc.queryForObject("SELECT count(*) FROM " + t + " WHERE owner IS NULL", Integer.class);
            assertEquals(0, semDono, "linhas sem dono em " + t);
        }
        assertEquals(ADMIN, jdbc.queryForObject(
                "SELECT author FROM conversation_message WHERE role = 'user' AND conversation_id = '123@g.us'", String.class));
        assertNull(jdbc.queryForObject(
                "SELECT author FROM conversation_message WHERE role = 'assistant' AND conversation_id = '123@g.us'", String.class));
        for (String sql : List.of("SELECT owner FROM app_setting WHERE setting_key = 'agent_group_jid' AND setting_value = '123@g.us'",
                "SELECT owner FROM lembrete WHERE titulo = 'Antigo'", "SELECT owner FROM squad WHERE slug = 'geral'",
                "SELECT owner FROM doc_node WHERE path = 'Empresa'",
                "SELECT owner FROM agent_conversation WHERE conversation_id = '123@g.us'")) {
            assertEquals(ADMIN, jdbc.queryForObject(sql, String.class), sql);
        }
        // o padrão de notificação semeado na V5 também é do admin
        assertEquals(9, jdbc.queryForObject("SELECT count(*) FROM notification_rule WHERE owner = ?", Integer.class, ADMIN));
    }

    @Test
    void cadaUsuarioNoProprioEspaco() {
        usuarioAna();
        assertEquals("123@g.us", Atual.como(ADMIN, () -> settings.agentGroupJid().orElse(null)));
        assertTrue(Atual.como(ANA, () -> settings.agentGroupJid()).isEmpty(), "Ana não vê a configuração do admin");

        Atual.como(ANA, () -> settings.set(SettingsService.AGENT_GROUP_JID, "999@g.us"));
        assertEquals("999@g.us", Atual.como(ANA, () -> settings.agentGroupJid().orElse(null)));
        assertEquals("123@g.us", Atual.como(ADMIN, () -> settings.agentGroupJid().orElse(null)), "o do admin não muda");

        assertEquals(0L, (long) Atual.como(ANA, () -> lembretes.count()));
        assertTrue(Atual.como(ADMIN, () -> lembretes.count()) >= 1);
        Long idAdmin = Atual.como(ADMIN, () -> lembretes.findAll().get(0).getId());
        assertTrue(Atual.como(ANA, () -> lembretes.findById(idAdmin)).isEmpty(), "Ana não acha o lembrete do admin pelo id");

        // ferramentas: Ana ganha as permissões padrão dela, sem mexer nas do admin
        int antes = jdbc.queryForObject("SELECT count(*) FROM tool_permission WHERE owner = ?", Integer.class, ADMIN);
        assertFalse(Atual.como(ANA, () -> catalogo.all()).isEmpty());
        assertEquals(antes, jdbc.queryForObject("SELECT count(*) FROM tool_permission WHERE owner = ?", Integer.class, ADMIN));
        assertTrue(Atual.como(ANA, () -> catalogo.permission("geomis__antiga")).isEmpty());
    }

    @Test
    void sininhoEDeCadaUsuario() {
        Long doAdmin = Atual.como(ADMIN, () -> caixa.guardar("ALERTA", "só do admin", "texto", "/").orElseThrow());
        Atual.como(ANA, () -> {
            caixa.guardar("ALERTA", "só da Ana", "texto", "/");
            caixa.marcarLida(doAdmin);
            caixa.remover(doAdmin);
            caixa.marcarTodasLidas();
            caixa.limpar();
            assertTrue(caixa.listar().isEmpty());
        });
        Atual.como(ADMIN, () -> {
            var itens = caixa.listar();
            assertEquals(List.of("só do admin"), itens.stream().map(i -> i.getTitle()).toList());
            assertNull(itens.get(0).getReadAt());
            for (int i = 0; i < 105; i++) caixa.guardar("ALERTA", "n" + i, "texto", "/");
            assertEquals(100, caixa.listar().size());
            caixa.limpar();
        });
        assertTrue(caixa.guardar("ALERTA", "sem usuário", "texto", "/").isEmpty());
    }

    @Test
    void semUsuarioNaoGravaComoSistema() {
        // gravar sem usuário definido cairia no tenant "*": o CHECK do banco recusa
        assertThrows(Exception.class, () -> Atual.sistema(() -> {
            settings.set("qualquer", "x");
            return null;
        }));
    }

    @Test
    void padraoDeModeloEEsforcoEDeCadaDono() {
        usuarioAna();
        Atual.como(ADMIN, () -> modelos.definirPadrao("opus", "max"));
        var padraoAdmin = conversas.padraoEfetivo(ADMIN);
        assertEquals("opus", padraoAdmin.choice().alias());
        assertEquals("max", padraoAdmin.effort());
        assertNotEquals("max", conversas.padraoEfetivo(ANA).effort(), "o padrão do admin não vale para a Ana");

        // sem chave de IA (e sem a chave do admin): a Ana não consegue nem salvar o padrão
        assertThrows(BusinessException.class, () -> Atual.como(ANA, () -> modelos.definirPadrao("sonnet", null)));
        // modelo inexistente, esforço inválido ou não aceito pelo modelo
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> modelos.definirPadrao("claude:../../x", null)));
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> modelos.definirPadrao("opus", "enorme")));
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> modelos.definirPadrao("haiku", "alto")));
        assertEquals("max", conversas.padraoEfetivo(ADMIN).effort(), "tentativa recusada não muda o padrão");

        // trocar de modelo na conversa: o esforço cai para o mais próximo e a nota avisa; vale só para a conversa
        AgentConversation c = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        Atual.como(ADMIN, () -> modelos.trocarModelo(c.getConversationId(), "opus"));
        Atual.como(ADMIN, () -> modelos.trocarEsforco(c.getConversationId(), "max"));
        var r = Atual.como(ADMIN, () -> modelos.trocarModelo(c.getConversationId(), "claude:claude-opus-4-1"));
        assertEquals("alto", r.conversation().getEffort());
        assertNotNull(r.note());
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> modelos.trocarEsforco(c.getConversationId(), "max")));
        assertEquals("opus", conversas.padraoEfetivo(ADMIN).choice().alias(), "o padrão não mudou com a troca da conversa");
    }

    @Test
    void conversaPrivadaCompartilhadaEPublica() {
        usuarioAna();
        AgentConversation c = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        Atual.como(ADMIN, () -> conversas.append(c.getConversationId(), "user", "plano secreto", "claude", null, ADMIN));
        String id = c.publicId();

        assertThrows(BusinessException.class, () -> conversas.webAccessible(ANA, id), "privada: Ana não vê");
        assertTrue(conversas.webRecent(ANA, 50).stream().noneMatch(x -> x.publicId().equals(id)));

        conversas.setVisibility(ADMIN, id, "COMPARTILHADO", List.of(ANA));
        assertNotNull(conversas.webAccessible(ANA, id));
        assertTrue(conversas.webRecent(ANA, 50).stream().anyMatch(x -> x.publicId().equals(id)));
        assertThrows(BusinessException.class, () -> conversas.webOwned(ANA, id), "só o dono muda a visibilidade");

        conversas.setVisibility(ADMIN, id, "PUBLICO", List.of());
        assertNotNull(conversas.webAccessible(ANA, id));
        conversas.setVisibility(ADMIN, id, "PRIVADO", List.of());
        assertThrows(BusinessException.class, () -> conversas.webAccessible(ANA, id));

        // comentário fica na conversa, mas não vai para o agente
        conversas.append(c.getConversationId(), ConversationService.COMMENT, "nota", null, null, ADMIN);
        assertTrue(conversas.history(conversas.webOwned(ADMIN, id)).stream().noneMatch(h -> h.content().contains("nota")));
    }

    @Test
    void conversaDoWhatsappApareceNosRecentesEContinuaNoPainel() throws Exception {
        usuarioAna();
        String jid = "5511999990000-1@g.us";
        String jidAna = "5511888880000@s.whatsapp.net";
        Atual.como(ADMIN, () -> {
            conversas.getOrCreate(jid);
            conversas.append(jid, "user", "oi pelo zap", "claude", null, ADMIN);
            conversas.append(jid, "assistant", "olá!", "claude", null);
            conversas.saveClaudeSession(jid, "sessao-1");
            return null;
        });
        Atual.como(ANA, () -> {
            conversas.getOrCreate(jidAna);
            conversas.append(jidAna, "user", "segredo da Ana", "claude", null, ANA);
            return null;
        });
        String publicId = jdbc.queryForObject("SELECT public_id::text FROM agent_conversation WHERE conversation_id = ?", String.class, jid);
        assertNotNull(publicId);
        assertNotEquals(jid, publicId);

        // listagem misturada (app + WhatsApp), só do dono, mais recente primeiro
        AgentConversation web = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        Atual.como(ADMIN, () -> { conversas.append(web.getConversationId(), "user", "do app", "claude", null, ADMIN); return null; });
        List<AgentConversation> recentes = conversas.webRecent(ADMIN, 50);
        assertEquals(web.getConversationId(), recentes.get(0).getConversationId());
        assertTrue(recentes.stream().anyMatch(c -> c.getConversationId().equals(jid)));
        assertTrue(recentes.stream().noneMatch(c -> c.getConversationId().equals(jidAna)), "conversa da Ana não aparece para o admin");
        assertTrue(conversas.webRecent(ANA, 50).stream().noneMatch(c -> c.getConversationId().equals(jid)));

        // abrir pelo id público: mesma conversa, mesmo contexto
        AgentConversation c = conversas.webAccessible(ADMIN, publicId);
        assertEquals(jid, c.getConversationId());
        assertEquals("sessao-1", c.getClaudeSessionId());
        assertEquals(List.of("oi pelo zap", "olá!"), conversas.history(c).stream().map(ConversationService.HistoryItem::content).toList());

        // continuar pelo painel grava na MESMA conversa; ao voltar ao WhatsApp o histórico inclui o que foi dito no painel
        Atual.como(ADMIN, () -> {
            conversas.append(jid, "user", "continuando no painel", "claude", null, ADMIN);
            conversas.append(jid, "assistant", "ok, no painel", "claude", null);
            return null;
        });
        assertEquals(4, conversas.history(conversas.getOrCreate(jid)).size());

        // dono errado = 404; WhatsApp nunca é compartilhado
        assertThrows(BusinessException.class, () -> conversas.webAccessible(ANA, publicId));
        assertThrows(BusinessException.class, () -> conversas.webOwned(ANA, publicId));
        assertThrows(BusinessException.class, () -> conversas.setVisibility(ADMIN, publicId, "PUBLICO", List.of()));

        // pela API: 404 para a Ana, lista com o canal para o admin
        assertEquals(404, get("/api/agent/conversations/" + publicId + "/messages", token(ANA)).statusCode());
        HttpResponse<String> lista = get("/api/agent/conversations?limit=50", token(ADMIN));
        assertEquals(200, lista.statusCode());
        assertTrue(lista.body().contains("\"channel\":\"whatsapp\"") && lista.body().contains(publicId));

        // excluir: some a conversa, as mensagens e o que só existia por causa dela
        jdbc.update("INSERT INTO tool_event (conversation_id, tool_key, status, owner) VALUES (?, 'geomis__x', 'ok', ?)", jid, ADMIN);
        conversas.webDelete(ADMIN, publicId);
        assertEquals(0, contar("agent_conversation", jid));
        assertEquals(0, contar("conversation_message", jid));
        assertEquals(0, contar("tool_event", jid));
    }

    private int contar(String tabela, String conversa) {
        return jdbc.queryForObject("SELECT count(*) FROM " + tabela + " WHERE conversation_id = ?", Integer.class, conversa);
    }

    @Test
    void arquivarListarRecuperarEExcluirSoOsProprios() throws Exception {
        usuarioAna();
        AgentConversation c = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        String cid = c.getConversationId();
        String id = c.publicId();
        Atual.como(ADMIN, () -> { conversas.append(cid, "user", "para arquivar", "claude", null, ADMIN); return null; });
        conversas.setVisibility(ADMIN, id, "COMPARTILHADO", List.of(ANA));

        // arquivar vale só para quem arquivou
        assertEquals(200, post("/api/agent/conversations/" + id + "/archive", token(ANA)).statusCode());
        assertTrue(conversas.webRecent(ANA, 500).stream().noneMatch(x -> x.publicId().equals(id)));
        assertTrue(conversas.webRecent(ADMIN, 500).stream().anyMatch(x -> x.publicId().equals(id)), "o dono continua vendo");
        assertTrue(get("/api/agent/conversations/archived", token(ANA)).body().contains(id));
        assertFalse(get("/api/agent/conversations/archived", token(ADMIN)).body().contains(id));
        assertEquals(200, post("/api/agent/conversations/" + id + "/restore", token(ANA)).statusCode());

        assertEquals(200, post("/api/agent/conversations/" + id + "/archive", token(ADMIN)).statusCode());
        assertTrue(conversas.webRecent(ADMIN, 500).stream().noneMatch(x -> x.publicId().equals(id)));
        assertTrue(conversas.webRecent(ANA, 500).stream().anyMatch(x -> x.publicId().equals(id)), "a participante continua vendo");
        assertNotEquals(id, Atual.como(ADMIN, () -> conversas.webCurrent(ADMIN)).publicId());
        assertTrue(get("/api/agent/conversations/archived", token(ADMIN)).body().contains(id));
        assertFalse(get("/api/agent/conversations/archived", token(ANA)).body().contains(id), "arquivadas são só as próprias");
        assertNotNull(conversas.arquivamentos(ADMIN).get(cid));
        // fala de outra pessoa não desarquiva a conversa do dono
        conversas.append(cid, "user", "da participante", "claude", null, ANA);
        assertTrue(conversas.isArchived(cid, ADMIN));
        assertEquals(2, contar("conversation_message", cid), "arquivar não apaga nada");
        assertTrue(get("/api/agent/conversations/" + id + "/messages", token(ADMIN)).body().contains("para arquivar"));

        assertEquals(200, post("/api/agent/conversations/" + id + "/restore", token(ADMIN)).statusCode());
        assertTrue(conversas.webRecent(ADMIN, 500).stream().anyMatch(x -> x.publicId().equals(id)));

        assertThrows(BusinessException.class, () -> conversas.webDelete(ANA, id));
        conversas.webArchive(ADMIN, id);
        conversas.webDelete(ADMIN, id);
        assertEquals(0, contar("agent_conversation", cid));
        assertEquals(0, contar("conversation_message", cid));
        assertEquals(0, contar("agent_conversation_share", cid));
        // resposta que chega depois da exclusão não vira mensagem órfã
        conversas.append(cid, "assistant", "tarde demais", null, null);
        assertEquals(0, contar("conversation_message", cid));
    }

    @Test
    void participanteSaiEmVezDeExcluir() throws Exception {
        usuarioAna();
        AgentConversation c = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        String cid = c.getConversationId();
        String id = c.publicId();
        Atual.como(ADMIN, () -> { conversas.append(cid, "user", "de saída", "claude", null, ADMIN); return null; });
        for (String vis : List.of("COMPARTILHADO", "PUBLICO")) {
            conversas.setVisibility(ADMIN, id, vis, List.of(ANA));
            assertThrows(BusinessException.class, () -> conversas.webLeave(ADMIN, id), "o dono não sai");
            assertThrows(BusinessException.class, () -> conversas.webDelete(ANA, id), "só o dono exclui");

            assertEquals(204, post("/api/agent/conversations/" + id + "/leave", token(ANA)).statusCode());

            assertTrue(conversas.webRecent(ANA, 500).stream().noneMatch(x -> x.publicId().equals(id)), vis);
            assertThrows(BusinessException.class, () -> conversas.webAccessible(ANA, id), vis);
            assertEquals(404, post("/api/agent/conversations/" + id + "/leave", token(ANA)).statusCode());
            assertEquals(1, contar("conversation_message", cid), "sair não apaga nada");
            assertTrue(conversas.webRecent(ADMIN, 500).stream().anyMatch(x -> x.publicId().equals(id)));
        }
        // o dono inclui de novo
        conversas.setVisibility(ADMIN, id, "COMPARTILHADO", List.of(ANA));
        assertNotNull(conversas.webAccessible(ANA, id));
        conversas.webDelete(ADMIN, id);
        assertEquals(0, contar("agent_conversation_usuario", cid));
    }

    @Test
    void comandoArquivarConversaDoWhatsapp() {
        String jid = "5511777770000@s.whatsapp.net";
        Atual.como(ADMIN, () -> {
            conversas.getOrCreate(jid);
            conversas.append(jid, "user", "assunto do zap", "claude", null, ADMIN);
            return null;
        });
        var cmd = comandos.stream().filter(x -> x.name().equals("/arquivar-conversa")).findFirst().orElseThrow();
        var ctx = new com.geomis.command.Command.Context(jid, "", jid);
        assertTrue(Atual.como(ANA, () -> cmd.run(ctx)).contains("Não há"), "conversa de outro dono");
        assertTrue(Atual.como(ADMIN, () -> cmd.run(ctx)).contains("arquivada"));
        assertTrue(conversas.webArchived(ADMIN, 100).stream().anyMatch(x -> x.getConversationId().equals(jid)));
        assertTrue(conversas.webRecent(ADMIN, 500).stream().noneMatch(x -> x.getConversationId().equals(jid)));
        assertTrue(Atual.como(ADMIN, () -> cmd.run(ctx)).contains("Não há"), "já arquivada");
        // nova mensagem do dono no chat traz a conversa de volta
        Atual.como(ADMIN, () -> { conversas.append(jid, "user", "voltei", "claude", null, ADMIN); return null; });
        assertTrue(conversas.webRecent(ADMIN, 500).stream().anyMatch(x -> x.getConversationId().equals(jid)));
    }

    HttpResponse<String> post(String path, String token) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Service-Token", SERVICE)
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void apiSoAdminNoModuloUsuarios() throws Exception {
        usuarioAna();
        assertEquals(200, get("/api/usuarios", token(ADMIN)).statusCode());
        assertEquals(403, get("/api/usuarios", token(ANA)).statusCode());
        assertEquals(403, get("/api/evolucao", token(ANA)).statusCode());
        HttpResponse<String> me = get("/api/me", token(ANA));
        assertEquals(200, me.statusCode());
        assertTrue(me.body().contains("\"admin\":false"), me.body());
        assertEquals(200, get("/api/lembretes", token(ANA)).statusCode());
        assertFalse(get("/api/lembretes", token(ANA)).body().contains("Antigo"), "Ana não lista o lembrete do admin");
        assertTrue(get("/api/lembretes", token(ADMIN)).body().contains("Antigo"));
    }

    @Test
    void bloquearDerrubaSessaoERemoverApagaOsDados() throws Exception {
        String bia = "bia@teste.com";
        AppUser u = usuarios.buscar(bia).orElseGet(() -> usuarios.criar(bia, "Bia", ADMIN));
        Atual.como(bia, () -> settings.set(SettingsService.AGENT_GROUP_JID, "555@g.us"));
        String t = token(bia);
        assertEquals(200, get("/api/me", t).statusCode());

        usuarios.ativo(u.getId(), false);
        assertEquals(401, get("/api/me", t).statusCode(), "bloqueada perde a sessão na hora");
        assertFalse(usuarios.podeEntrar(bia));

        usuarios.remover(u.getId());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM app_setting WHERE owner = ?", Integer.class, bia));
        assertTrue(usuarios.buscar(bia).isEmpty());
    }

    @Test
    void gatewayDeSegredos() {
        AgentConversation c = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN));
        String id = c.getConversationId();
        Atual.como(ADMIN, () -> conversas.append(id, "user", "oi", "claude", null, ADMIN)); // não vazia: a próxima é outra
        String chave = "sk-ant-api03-" + "Ab9x".repeat(10);
        String gh = "ghp_" + "Zq7k".repeat(9);

        CofreDeSegredos.Mascara m = cofre.abrir(id);
        String oculto = m.ocultar("minha chave " + chave + " e o token " + gh + " e de novo " + chave);
        assertEquals("minha chave <secret_1> e o token <secret_2> e de novo <secret_1>", oculto);

        // No banco só o valor cifrado; outra mensagem (outro Mascara) reaproveita o mesmo número
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM secret_vault WHERE valor LIKE ?", Integer.class, "%" + chave + "%"));
        CofreDeSegredos.Mascara depois = cofre.abrir(id);
        assertEquals("<secret_2> primeiro", depois.ocultar(gh + " primeiro"));
        assertEquals("use " + chave + " e <secret_99>", depois.revelar("use <secret_1> e <secret_99>"));

        // Ferramentas: só as skills que guardam no espaço do usuário recebem o valor
        Map<String, Object> args = Map.of("conteudo", "token <secret_2>");
        assertEquals("token " + gh, cofre.argumentos(id, "geomis__salvar_doc", args).get("conteudo"));
        assertEquals("token <secret_2>", cofre.argumentos(id, "github__create_issue", args).get("conteudo"));
        assertEquals("token <secret_2>", cofre.argumentos(id, "geomis__salvar_arquivo_site", args).get("conteudo"));

        // Outra conversa tem a própria numeração e não revela os segredos desta
        String outra = Atual.como(ADMIN, () -> conversas.webCreate(ADMIN)).getConversationId();
        assertEquals("<secret_1>", cofre.abrir(outra).revelar("<secret_1>"));
    }

    /** Agente de código (REGRAS.md 18.2): como referência, só entram sites do dono do pedido. */
    @Test
    void siteDeReferenciaSoDoDonoDoPedido() {
        Atual.como(ANA, () -> { sites.create("referencia-da-ana", "Ref"); });
        var selecao = List.of(new com.geomis.evolucao.ReferenciasSites.Selecao("referencia-da-ana", null));
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> referencias.montar(ADMIN, selecao)));
        assertFalse(Atual.como(ANA, () -> referencias.montar(ANA, selecao)).vazio());
        Atual.como(ANA, () -> sites.delete("referencia-da-ana"));
    }

    @Test
    void arquivosDeSiteComVersoesERestauracao() throws Exception {
        usuarioAna();
        String skillsAdmin = token(ADMIN);
        Atual.como(ADMIN, () -> sites.create("versoes-teste", "Teste"));
        String original = "<nav>Andamento</nav>" + "x".repeat(30_000);
        Atual.como(ADMIN, () -> sites.writeFile("versoes-teste", "fluxos.html", original));
        assertTrue(Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).isEmpty(), "arquivo novo não tem versão");

        // edição recusada não salva nada nem cria versão
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> sites.editFile("versoes-teste", "fluxos.html",
                List.of(new com.geomis.sites.SiteTexto.Edicao("Andamento", "A"), new com.geomis.sites.SiteTexto.Edicao("não há", "B")))));
        assertEquals(original, Atual.como(ADMIN, () -> sites.readFile("versoes-teste", "fluxos.html").getContent()));
        assertTrue(Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).isEmpty());

        var g = Atual.como(ADMIN, () -> sites.editFile("versoes-teste", "fluxos.html",
                List.of(new com.geomis.sites.SiteTexto.Edicao("<nav>Andamento</nav>", "<nav></nav>"))));
        assertEquals(original.length(), g.antes());
        assertEquals(original.length() - 9, g.depois());
        Long versao = Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).get(0).getId();

        // outro usuário não lista nem restaura, e uma versão não vale para outro arquivo
        assertThrows(BusinessException.class, () -> Atual.como(ANA, () -> sites.versions("versoes-teste", "fluxos.html")));
        assertThrows(BusinessException.class, () -> Atual.como(ANA, () -> sites.restoreVersion("versoes-teste", "fluxos.html", versao)));
        assertThrows(BusinessException.class, () -> Atual.como(ADMIN, () -> sites.restoreVersion("versoes-teste", "index.html", versao)));

        // restauração pelo painel
        HttpResponse<String> r = send("POST", "/api/sites/versoes-teste/file/restaurar", skillsAdmin,
                "{\"path\":\"fluxos.html\",\"versao\":" + versao + "}");
        assertEquals(200, r.statusCode(), r.body());
        assertEquals(original, Atual.como(ADMIN, () -> sites.readFile("versoes-teste", "fluxos.html").getContent()));
        assertEquals(2, Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).size(), "o que estava antes virou versão");
        assertEquals(200, get("/api/sites/versoes-teste/file/versoes?path=fluxos.html", skillsAdmin).statusCode());

        // só as 20 últimas; apagar o arquivo mantém o histórico e dá para recuperar
        for (int i = 0; i < 25; i++) {
            String c = "v" + i;
            Atual.como(ADMIN, () -> sites.writeFile("versoes-teste", "fluxos.html", c));
        }
        assertEquals(20, Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).size());
        Atual.como(ADMIN, () -> sites.deleteFile("versoes-teste", "fluxos.html"));
        Long ultima = Atual.como(ADMIN, () -> sites.versions("versoes-teste", "fluxos.html")).get(0).getId();
        Atual.como(ADMIN, () -> sites.restoreVersion("versoes-teste", "fluxos.html", ultima));
        assertEquals("v24", Atual.como(ADMIN, () -> sites.readFile("versoes-teste", "fluxos.html").getContent()));

        // apagar o site leva as versões
        Atual.como(ADMIN, () -> sites.delete("versoes-teste"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM site_file_versao", Integer.class));
    }

    @Test
    void sugestoesUsuarioEscreveAdminSoLe() throws Exception {
        usuarioAna();
        String bia = "bia2@teste.com";
        if (usuarios.buscar(bia).isEmpty()) usuarios.criar(bia, "Bia", ADMIN);
        String ana = token(ANA), admin = token(ADMIN), tBia = token(bia);

        HttpResponse<String> criada = send("POST", "/api/sugestoes", ana, "{\"texto\":\"Modo escuro no PDF\"}");
        assertEquals(201, criada.statusCode(), criada.body());
        long id = Long.parseLong(criada.body().replaceAll(".*\"id\":(\\d+).*", "$1"));

        assertTrue(get("/api/sugestoes", ana).body().contains("Modo escuro no PDF"));
        assertTrue(get("/api/sugestoes", admin).body().contains("Modo escuro no PDF"), "o admin vê as de todos");
        assertFalse(get("/api/sugestoes", tBia).body().contains("Modo escuro no PDF"), "outro usuário não vê");
        assertEquals(403, send("POST", "/api/sugestoes", admin, "{\"texto\":\"x\"}").statusCode(), "admin só lê");
        assertEquals(404, send("DELETE", "/api/sugestoes/" + id, tBia, null).statusCode(), "não apaga a de outro");
        assertEquals(204, send("DELETE", "/api/sugestoes/" + id, admin, null).statusCode(), "admin apaga");
        assertFalse(get("/api/sugestoes", ana).body().contains("Modo escuro no PDF"));
    }

    @Test
    void loginPedeSenhaEPrimeiroAcessoObrigaATroca() throws Exception {
        assertTrue(senhas.confere(ADMIN, "@admin123"), "seed do admin");
        assertThrows(BusinessException.class, () -> login.requestCode(ADMIN, "senha-errada-123", null, LoginService.Origem.DESCONHECIDA));
        assertThrows(BusinessException.class, () -> login.requestCode("ninguem@teste.com", "@admin123", null, LoginService.Origem.DESCONHECIDA));
        assertDoesNotThrow(() -> login.requestCode(ADMIN, "@admin123", null, LoginService.Origem.DESCONHECIDA));

        jdbc.update("UPDATE user_password SET trocar = true WHERE email = ?", ADMIN);
        String t = token(ADMIN), outra = token(ADMIN);
        assertEquals(403, get("/api/lembretes", t).statusCode(), "nada antes de trocar");
        assertTrue(get("/api/me", t).body().contains("\"trocarSenha\":true"));
        assertEquals(400, send("PUT", "/api/me/senha", t, "{\"atual\":\"@admin123\",\"nova\":\"curta\"}").statusCode());
        assertEquals(400, send("PUT", "/api/me/senha", t, "{\"atual\":\"errada\",\"nova\":\"Nova-Senha-Forte-42\"}").statusCode());
        assertEquals(204, send("PUT", "/api/me/senha", t, "{\"atual\":\"@admin123\",\"nova\":\"Nova-Senha-Forte-42\"}").statusCode());
        assertEquals(200, get("/api/lembretes", t).statusCode());
        assertEquals(401, get("/api/me", outra).statusCode(), "as outras sessões caem");
        assertFalse(senhas.confere(ADMIN, "@admin123"));
        assertTrue(senhas.confere(ADMIN, "Nova-Senha-Forte-42"));
        assertTrue(jdbc.queryForObject("SELECT hash FROM user_password WHERE email = ?", String.class, ADMIN).startsWith("$2"), "BCrypt");
    }

    @Test
    void adminDaSenhaTemporariaAoUsuario() throws Exception {
        usuarioAna();
        long id = usuarios.buscar(ANA).orElseThrow().getId();
        String admin = token(ADMIN), ana = token(ANA);
        assertEquals(400, send("PUT", "/api/usuarios/" + id + "/senha", admin, "{\"senha\":\"1234567890\"}").statusCode(), "senha fraca");
        assertEquals(403, send("PUT", "/api/usuarios/" + id + "/senha", ana, "{\"senha\":\"Temporaria-123\"}").statusCode(), "só o admin");
        assertEquals(204, send("PUT", "/api/usuarios/" + id + "/senha", admin, "{\"senha\":\"Temporaria-123\"}").statusCode());
        assertEquals(401, get("/api/me", ana).statusCode(), "as sessões dela caem");
        assertTrue(senhas.precisaTrocar(ANA));
        assertTrue(senhas.confere(ANA, "Temporaria-123"));
        jdbc.update("UPDATE user_password SET trocar = false WHERE email = ?", ANA);
    }

    @Test
    void tentativaErradaAvisaPorEmailSemSpam() {
        String carla = "carla@teste.com";
        if (usuarios.buscar(carla).isEmpty()) usuarios.criar(carla, "Carla", ADMIN);
        var origem = new LoginService.Origem("203.0.113.7", "Navegador de teste");
        for (int i = 0; i < 4; i++) {
            assertThrows(BusinessException.class, () -> login.requestCode(carla, "senha-errada-123", null, origem));
        }
        // 1º erro avisa; 2º a 4º, dentro de 10 min, não
        org.mockito.Mockito.verify(mailer, org.mockito.Mockito.times(1)).sendAlert(
                org.mockito.ArgumentMatchers.eq(carla), org.mockito.ArgumentMatchers.eq("senha errada"),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("203.0.113.7"),
                org.mockito.ArgumentMatchers.eq("Navegador de teste"), org.mockito.ArgumentMatchers.isNull());
        // 5º erro bloqueia: 429 genérico e aviso de bloqueio (com o tempo) por e-mail
        BusinessException e = assertThrows(BusinessException.class, () -> login.requestCode(carla, "senha-errada-123", null, origem));
        assertEquals(429, e.status().value());
        // Mensagem genérica: não entrega o tempo nem o limite (o tempo só vai no e-mail ao dono)
        assertEquals("Muitas tentativas erradas. Tente de novo mais tarde.", e.getMessage());
        assertFalse(e.getMessage().matches(".*\\d.*"), e.getMessage());
        org.mockito.Mockito.verify(mailer).sendAlert(org.mockito.ArgumentMatchers.eq(carla), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("10 min"));
        // E-mail sem conta: erra, mas ninguém recebe aviso
        assertThrows(BusinessException.class, () -> login.requestCode("fantasma@teste.com", "x-123456789", null, origem));
        org.mockito.Mockito.verify(mailer, org.mockito.Mockito.never()).sendAlert(org.mockito.ArgumentMatchers.eq("fantasma@teste.com"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void captchaErradoNaoTestaSenhaNemContaErro() {
        String duda = "duda@teste.com";
        if (usuarios.buscar(duda).isEmpty()) usuarios.criar(duda, "Duda", ADMIN);
        org.mockito.Mockito.doReturn(false).when(captcha).confere(org.mockito.ArgumentMatchers.eq("token-de-robo"), org.mockito.ArgumentMatchers.any());
        for (int i = 0; i < 8; i++) {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> login.requestCode(duda, "qualquer-senha-1", "token-de-robo", LoginService.Origem.DESCONHECIDA));
            assertEquals(400, e.status().value(), "captcha errado = 400, nunca 429: não trava a conta de quem é dono");
        }
        org.mockito.Mockito.verify(mailer, org.mockito.Mockito.never()).sendAlert(org.mockito.ArgumentMatchers.eq(duda),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        // Com captcha certo, a senha volta a ser conferida normalmente (aqui errada: 401)
        BusinessException e = assertThrows(BusinessException.class,
                () -> login.requestCode(duda, "qualquer-senha-1", "token-bom", LoginService.Origem.DESCONHECIDA));
        assertEquals(401, e.status().value());
    }

    // ---------- apoio ----------

    HttpResponse<String> send(String method, String path, String token, String json) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Service-Token", SERVICE)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json))
                .build();
        return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }

    void usuarioAna() {
        if (usuarios.buscar(ANA).isEmpty()) usuarios.criar(ANA, "Ana", ADMIN);
    }

    String token(String email) {
        String jti = UUID.randomUUID().toString();
        OffsetDateTime exp = OffsetDateTime.now().plusHours(1);
        sessoes.save(new AuthSession(jti, email, "teste", exp));
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("geomis").subject(email).id(jti)
                .issuedAt(Instant.now()).expiresAt(exp.toInstant()).build();
        return jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Service-Token", SERVICE)
                .header("Authorization", "Bearer " + token)
                .GET().build();
        return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }
}
