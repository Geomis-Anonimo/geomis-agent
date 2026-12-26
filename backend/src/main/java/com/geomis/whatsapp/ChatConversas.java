package com.geomis.whatsapp;

import com.geomis.agent.AgentConversation;
import com.geomis.agent.AgentConversationRepository;
import com.geomis.agent.ConversationMessage;
import com.geomis.agent.ConversationMessageRepository;
import com.geomis.agent.ConversationUsuarioRepository;
import com.geomis.usuarios.Atual;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conversa ativa de cada chat do WhatsApp: /listar-conversas e /continuar-conversa (REGRAS.md 11.1).
 * Só conversas do dono. A lista numerada fica na memória (vale até o backend reiniciar).
 */
@Service
public class ChatConversas {
    static final int LIMITE = 10;
    static final int TRECHO = 80;
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final ChatLinkRepository links;
    private final AgentConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final ConversationUsuarioRepository estados;
    private final Map<String, List<String>> ultimasListas = new ConcurrentHashMap<>();

    public ChatConversas(ChatLinkRepository links, AgentConversationRepository conversations,
                         ConversationMessageRepository messages, ConversationUsuarioRepository estados) {
        this.estados = estados;
        this.links = links;
        this.conversations = conversations;
        this.messages = messages;
    }

    /** Conversa que este chat usa: a ligada (se ainda existir e for do dono) ou a própria (id = JID). */
    @Transactional(readOnly = true)
    public String ativa(String chatJid) {
        return links.findById(chatJid)
                .map(ChatLink::getConversationId)
                .filter(id -> conversations.findById(id).filter(c -> dono(c) && !arquivada(c)).isPresent())
                .orElse(chatJid);
    }

    @Transactional
    public String listar(String chatJid) {
        List<AgentConversation> lista = conversations.minhasConversas(Atual.email(), PageRequest.of(0, LIMITE));
        if (lista.isEmpty()) return "Ainda não há conversas.";
        String atual = ativa(chatJid);
        ultimasListas.put(chatJid, lista.stream().map(AgentConversation::getConversationId).toList());
        StringBuilder sb = new StringBuilder("💬 Conversas recentes\n");
        int n = 1;
        for (AgentConversation c : lista) {
            boolean web = c.isWeb();
            sb.append("\n*").append(n++).append(".* ").append(titulo(c))
              .append(" — ").append(c.getLastMessageAt().atZoneSameInstant(OutboundService.ZONE).format(DATA))
              .append(" — ").append(web ? "💻 App" : "📱 WhatsApp");
            if (c.getConversationId().equals(atual)) sb.append(" (atual)");
            sb.append("\n_").append(trecho(ultimaFala(c.getConversationId()))).append("_\n");
        }
        sb.append("\nPara continuar uma: /continuar-conversa <número>");
        return sb.toString().stripTrailing();
    }

    @Transactional
    public String continuar(String chatJid, String arg) {
        arg = arg == null ? "" : arg.strip();
        if (arg.isEmpty() || arg.equalsIgnoreCase("atual")) {
            links.findById(chatJid).ifPresent(links::delete);
            return "✅ Este chat voltou para a conversa própria dele.";
        }
        List<String> lista = ultimasListas.get(chatJid);
        if (lista == null) return "⚠️ Antes, envie /listar-conversas para ver os números.";
        int n;
        try {
            n = Integer.parseInt(arg);
        } catch (NumberFormatException e) {
            return "⚠️ Uso: /continuar-conversa <número> (ou sem número para voltar à conversa própria deste chat).";
        }
        if (n < 1 || n > lista.size())
            return "⚠️ Não existe a conversa " + arg + ". Escolha de 1 a " + lista.size() + " (da última /listar-conversas).";
        Optional<AgentConversation> alvo = conversations.findById(lista.get(n - 1)).filter(ChatConversas::naoNula).filter(c -> dono(c) && !arquivada(c));
        if (alvo.isEmpty()) return "⚠️ Essa conversa não existe mais. Envie /listar-conversas de novo.";
        AgentConversation c = alvo.get();
        if (c.getConversationId().equals(chatJid)) {
            links.findById(chatJid).ifPresent(links::delete);
        } else {
            ChatLink l = links.findById(chatJid).orElseGet(() -> new ChatLink(chatJid, c.getConversationId()));
            l.setConversationId(c.getConversationId());
            links.save(l);
        }
        StringBuilder sb = new StringBuilder("✅ Agora este chat continua a conversa *").append(titulo(c)).append("* (")
                .append(c.isWeb() ? "💻 App" : "📱 WhatsApp").append(").");
        List<ConversationMessage> ult = new ArrayList<>(messages.findByConversationIdAndCreatedAtAfterAndRoleInOrderByCreatedAtDesc(
                c.getConversationId(), c.getContextSince(), List.of("user", "assistant"), PageRequest.of(0, 2)));
        Collections.reverse(ult);
        for (ConversationMessage m : ult)
            sb.append("\n\n").append("user".equals(m.getRole()) ? "Você: " : "Agente: ").append(trecho(m.getContent(), 300));
        return sb.toString();
    }

    private boolean arquivada(AgentConversation c) {
        return estados.existsByConversationIdAndEmailAndArchivedAtIsNotNull(c.getConversationId(), c.getOwner());
    }

    private static boolean naoNula(AgentConversation c) { return c != null; }

    private static boolean dono(AgentConversation c) { return Atual.email().equals(c.getOwner()); }

    private String ultimaFala(String conversationId) {
        List<ConversationMessage> l = messages.findByConversationIdOrderByCreatedAtDesc(conversationId, PageRequest.of(0, 1));
        return l.isEmpty() ? "" : l.get(0).getContent();
    }

    private static String titulo(AgentConversation c) {
        String t = c.getTitle();
        return t == null || t.isBlank() ? "Sem título" : t.replace("*", "").replace("_", " ");
    }

    static String trecho(String s) { return trecho(s, TRECHO); }

    static String trecho(String s, int max) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").replace("_", " ").replace("*", "").strip();
        return t.length() > max ? t.substring(0, max - 1) + "…" : t;
    }
}
