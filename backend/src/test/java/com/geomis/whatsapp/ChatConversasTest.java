package com.geomis.whatsapp;

import com.geomis.agent.*;
import com.geomis.command.Command;
import com.geomis.command.CommandService;
import com.geomis.monitor.MonitorWatcher;
import com.geomis.settings.SettingsService;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatConversasTest {
    static final String DONO = "dono@teste.com";
    static final String JID = "5511999990000@s.whatsapp.net";

    ChatLinkRepository links = mock(ChatLinkRepository.class);
    AgentConversationRepository convs = mock(AgentConversationRepository.class);
    ConversationMessageRepository msgs = mock(ConversationMessageRepository.class);
    ChatConversas chats = new ChatConversas(links, convs, msgs, org.mockito.Mockito.mock(com.geomis.agent.ConversationUsuarioRepository.class));
    Map<String, ChatLink> tabela = new HashMap<>();
    AgentConversation web, zap, outra;

    AgentConversation conv(String id, String owner, String titulo) {
        var c = new AgentConversation(id, ModelCatalog.resolve("sonnet").orElseThrow(), owner);
        c.messageAdded("user", titulo);
        when(convs.findById(id)).thenReturn(Optional.of(c));
        return c;
    }

    @BeforeEach
    void setUp() {
        web = conv("web:" + UUID.randomUUID(), DONO, "Plano de obra");
        zap = conv(JID, DONO, "WhatsApp (privado)");
        outra = conv("web:" + UUID.randomUUID(), "outro@teste.com", "Segredo alheio");
        when(convs.minhasConversas(eq(DONO), any(Pageable.class))).thenReturn(List.of(web, zap));
        when(links.findById(anyString())).thenAnswer(i -> Optional.ofNullable(tabela.get(i.getArgument(0))));
        when(links.save(any())).thenAnswer(i -> {
            ChatLink l = i.getArgument(0);
            tabela.put("5511999990000@s.whatsapp.net", l);
            return l;
        });
        doAnswer(i -> { tabela.clear(); return null; }).when(links).delete(any());
        when(msgs.findByConversationIdOrderByCreatedAtDesc(eq(web.getConversationId()), any()))
                .thenReturn(List.of(new ConversationMessage(web.getConversationId(), "assistant",
                        "x".repeat(200), "claude", "m", null)));
        when(msgs.findByConversationIdAndCreatedAtAfterAndRoleInOrderByCreatedAtDesc(eq(web.getConversationId()), any(), any(), any()))
                .thenReturn(List.of(new ConversationMessage(web.getConversationId(), "assistant", "Resposta", "claude", "m", null),
                        new ConversationMessage(web.getConversationId(), "user", "Pergunta", "claude", "m", DONO)));
    }

    @Test
    void listaNumeradaComOrigemTrechoEMarcaDeAtual() {
        String r = Atual.como(DONO, () -> chats.listar(JID));
        assertTrue(r.indexOf("*1.* Plano de obra") < r.indexOf("*2.* WhatsApp (privado)"), r);
        assertTrue(r.contains("💻 App\n_" + "x".repeat(79) + "…_"), r);
        assertTrue(r.contains("📱 WhatsApp (atual)"), r);
        assertFalse(r.contains("Segredo alheio"));
    }

    @Test
    void continuarPorNumeroLigaOChatEMostraAsUltimasFalas() {
        Atual.como(DONO, () -> chats.listar(JID));
        String r = Atual.como(DONO, () -> chats.continuar(JID, "1"));
        assertTrue(r.contains("Plano de obra"), r);
        assertTrue(r.indexOf("Você: Pergunta") < r.indexOf("Agente: Resposta"), r);
        assertEquals(web.getConversationId(), Atual.como(DONO, () -> chats.ativa(JID)));
        assertTrue(Atual.como(DONO, () -> chats.listar(JID)).contains("💻 App (atual)"));
    }

    @Test
    void voltarParaAPropria() {
        Atual.como(DONO, () -> chats.listar(JID));
        Atual.como(DONO, () -> chats.continuar(JID, "1"));
        String r = Atual.como(DONO, () -> chats.continuar(JID, ""));
        assertTrue(r.contains("voltou"), r);
        assertEquals(JID, Atual.como(DONO, () -> chats.ativa(JID)));
        Atual.como(DONO, () -> chats.continuar(JID, "1"));
        Atual.como(DONO, () -> chats.continuar(JID, "atual"));
        assertEquals(JID, Atual.como(DONO, () -> chats.ativa(JID)));
    }

    @Test
    void numeroInvalidoOuSemLista() {
        assertTrue(Atual.como(DONO, () -> chats.continuar(JID, "1")).contains("/listar-conversas"));
        Atual.como(DONO, () -> chats.listar(JID));
        assertTrue(Atual.como(DONO, () -> chats.continuar(JID, "3")).contains("1 a 2"));
        assertTrue(Atual.como(DONO, () -> chats.continuar(JID, "0")).contains("Não existe"));
        assertTrue(Atual.como(DONO, () -> chats.continuar(JID, "abc")).contains("Uso"));
        assertEquals(JID, Atual.como(DONO, () -> chats.ativa(JID)));
    }

    @Test
    void ligacaoParaConversaDeOutroDonoNaoVale() {
        tabela.put(JID, new ChatLink(JID, outra.getConversationId()));
        assertEquals(JID, Atual.como(DONO, () -> chats.ativa(JID)));
    }

    @Test
    void proximaMensagemDoChatUsaAConversaEscolhida() {
        AgentClient agent = mock(AgentClient.class);
        AgentMessenger messenger = mock(AgentMessenger.class);
        CommandService commands = mock(CommandService.class);
        when(commands.resolve(any())).thenReturn(new com.geomis.command.CommandResolver.NotCommand());
        when(agent.chat(anyString(), anyString(), any(), anyString())).thenReturn("ok");
        MessageRouter router = new MessageRouter(messenger, mock(SettingsService.class), commands, List.of(),
                mock(MonitorWatcher.class), agent, Runnable::run, Runnable::run, mock(SendPolicy.class), chats);

        Atual.como(DONO, () -> chats.listar(JID));
        Atual.como(DONO, () -> chats.continuar(JID, "1"));
        Atual.como(DONO, () -> router.handleOwner(JID, "e agora?"));

        verify(agent).chat(web.getConversationId(), "e agora?", null, "whatsapp");
        verify(messenger).send(JID, "ok"); // a resposta continua no chat onde o dono escreveu
    }
}
