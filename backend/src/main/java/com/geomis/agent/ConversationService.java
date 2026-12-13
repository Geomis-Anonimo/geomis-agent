package com.geomis.agent;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Conversas do agente: modelo escolhido e histórico, guardados no Postgres do Geomis.
 * Conversas não são filtradas pelo dono no Hibernate: podem ser compartilhadas (REGRAS.md 19.4).
 * O acesso é conferido aqui: o dono faz tudo; quem participa (compartilhada com ele, ou pública) lê e escreve.
 */
@Service
public class ConversationService {

    /** Quantas mensagens anteriores vão como contexto quando não há sessão do Claude para retomar. */
    static final int HISTORY_LIMIT = 30;
    public static final String COMMENT = "comment";
    static final int MAX_SHARES = 50;

    public record HistoryItem(String role, String content) {}

    private final AgentConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final ConversationShareRepository shares;
    private final UsuarioService usuarios;
    private final ModelCatalog.Choice defaultChoice;
    private final Optional<ModelCatalog.Choice> fallback;

    public ConversationService(AgentConversationRepository conversations, ConversationMessageRepository messages,
                               ConversationShareRepository shares, UsuarioService usuarios, GeomisProperties props) {
        this.conversations = conversations;
        this.messages = messages;
        this.shares = shares;
        this.usuarios = usuarios;
        this.defaultChoice = ModelCatalog.resolve(props.agentDefaultModel())
                .orElse(ModelCatalog.resolve("sonnet").orElseThrow());
        this.fallback = ModelCatalog.resolve(props.agentFallbackModel());
    }

    /** Conversa pelo id interno. Nova (WhatsApp): o dono é o usuário atual. */
    @Transactional
    public AgentConversation getOrCreate(String conversationId) {
        return conversations.findById(conversationId)
                .orElseGet(() -> conversations.save(new AgentConversation(conversationId, defaultChoice, Atual.email())));
    }

    @Transactional
    public AgentConversation setModel(String conversationId, String aliasOrId) {
        ModelCatalog.Choice choice = ModelCatalog.resolve(aliasOrId)
                .orElseThrow(() -> new BusinessException("Modelo desconhecido: \"" + aliasOrId + "\"."));
        AgentConversation c = getOrCreate(conversationId);
        c.apply(choice);
        return conversations.save(c);
    }

    @Transactional
    public void saveClaudeSession(String conversationId, String sessionId) {
        conversations.findById(conversationId).ifPresent(c -> c.setClaudeSessionId(sessionId));
    }

    @Transactional
    public void resetContext(String conversationId) {
        AgentConversation c = getOrCreate(conversationId);
        c.resetContext();
    }

    /** Grava uma mensagem. author = e-mail de quem escreveu (null nas respostas do agente). */
    @Transactional
    public void append(String conversationId, String role, String content, String provider, String model, String author) {
        messages.save(new ConversationMessage(conversationId, role, content, provider, model, author));
        conversations.findById(conversationId).ifPresent(c -> c.messageAdded(role, content)); // título: só de "user"
    }

    /** Resposta do agente (ou do sistema, ex.: aprovação) na conversa. */
    @Transactional
    public void append(String conversationId, String role, String content, String provider, String model) {
        append(conversationId, role, content, provider, model, null);
    }

    // ---------- conversas do painel (Recentes) ----------

    /**
     * Recentes do usuário: as dele (do app e do WhatsApp), as compartilhadas com ele e as públicas.
     * Conversas vazias não entram.
     */
    @Transactional(readOnly = true)
    public List<AgentConversation> webRecent(String email, int limit) {
        return conversations.recentes(email, PageRequest.of(0, Math.min(Math.max(limit, 1), 100)));
    }

    /** Conversa nova. Reaproveita uma vazia, se houver; herda o modelo da última usada. */
    @Transactional
    public AgentConversation webCreate(String owner) {
        Optional<AgentConversation> empty = conversations.vaziaDoDono(owner);
        if (empty.isPresent()) return empty.get();
        ModelCatalog.Choice choice = conversations.findFirstByOwnerOrderByUpdatedAtDesc(owner)
                .flatMap(c -> ModelCatalog.resolve(c.getModelAlias()))
                .orElse(defaultChoice);
        return conversations.save(AgentConversation.web(owner, choice));
    }

    /** Conversa que o painel abre sem escolha: a mais recente do próprio usuário, ou uma nova. */
    @Transactional
    public AgentConversation webCurrent(String owner) {
        List<AgentConversation> recent = conversations.minhasRecentes(owner, PageRequest.of(0, 1));
        return recent.isEmpty() ? webCreate(owner) : recent.get(0);
    }

    /** Só o dono (apagar, trocar visibilidade). De outro dono = não existe. */
    @Transactional(readOnly = true)
    public AgentConversation webOwned(String owner, String publicId) {
        AgentConversation c = web(publicId);
        if (!owner.equals(c.getOwner())) throw notFound();
        return c;
    }

    /** Dono ou participante (ler, escrever, trocar o modelo). Sem acesso = não existe. */
    @Transactional(readOnly = true)
    public AgentConversation webAccessible(String email, String publicId) {
        AgentConversation c = web(publicId);
        if (!canAccess(email, c)) throw notFound();
        return c;
    }

    boolean canAccess(String email, AgentConversation c) {
        if (email.equals(c.getOwner())) return true;
        if (!c.isWeb()) return false; // conversa do WhatsApp: só o dono, nunca compartilhada nem pública
        return switch (c.getVisibilidade()) {
            case AgentConversation.PUBLICO -> true;
            case AgentConversation.COMPARTILHADO -> shares.existsByConversationIdAndEmail(c.getConversationId(), email);
            default -> false;
        };
    }

    /** Apaga a conversa e as mensagens (o registro de ferramentas e aprovações fica, para auditoria). */
    @Transactional
    public void webDelete(String owner, String publicId) {
        AgentConversation c = webOwned(owner, publicId);
        messages.deleteByConversationId(c.getConversationId());
        shares.deleteByConversationId(c.getConversationId());
        conversations.delete(c);
    }

    /** Quantas mensagens a conversa tem (inclui comentários). */
    @Transactional(readOnly = true)
    public long messageCount(String conversationId) {
        return messages.countByConversationId(conversationId);
    }

    /**
     * Apaga a conversa de um chat do WhatsApp (mensagens, sessão do Claude, compartilhamentos e o mapa de segredos,
     * por cascata). tool_event e tool_approval ficam. A próxima mensagem cria uma conversa nova.
     */
    @Transactional
    public void deleteChat(String conversationId) {
        messages.deleteByConversationId(conversationId);
        shares.deleteByConversationId(conversationId);
        conversations.findById(conversationId).ifPresent(conversations::delete);
    }

    /** Visibilidade e, em COMPARTILHADO, com quem (só pessoas que podem entrar no app). Só o dono. */
    @Transactional
    public AgentConversation setVisibility(String owner, String publicId, String visibilidade, Collection<String> emails) {
        AgentConversation c = webOwned(owner, publicId);
        if (!c.isWeb()) throw new BusinessException("Conversas do WhatsApp são sempre privadas.");
        String v = visibilidade == null ? "" : visibilidade.toUpperCase(Locale.ROOT);
        if (!Set.of(AgentConversation.PRIVADO, AgentConversation.COMPARTILHADO, AgentConversation.PUBLICO).contains(v)) {
            throw new BusinessException("Visibilidade inválida.");
        }
        shares.deleteByConversationId(c.getConversationId());
        shares.flush();
        if (v.equals(AgentConversation.COMPARTILHADO)) {
            Set<String> validos = new TreeSet<>();
            for (String e : emails == null ? List.<String>of() : emails) {
                String n = e == null ? "" : e.strip().toLowerCase(Locale.ROOT);
                if (n.isEmpty() || n.equals(owner)) continue;
                if (!usuarios.podeEntrar(n)) throw new BusinessException("Pessoa não encontrada: " + n);
                validos.add(n);
            }
            if (validos.isEmpty()) throw new BusinessException("Escolha com quem compartilhar.");
            if (validos.size() > MAX_SHARES) throw new BusinessException("No máximo " + MAX_SHARES + " pessoas.");
            for (String e : validos) shares.save(new ConversationShare(c.getConversationId(), e));
        }
        c.setVisibilidade(v);
        return conversations.save(c);
    }

    @Transactional(readOnly = true)
    public List<String> sharedWith(String conversationId) {
        return shares.findByConversationId(conversationId).stream().map(ConversationShare::getEmail).sorted().toList();
    }

    private AgentConversation web(String publicId) {
        if (publicId == null || !WEB_ID.matcher(publicId).matches()) throw notFound();
        return conversations.findByPublicId(java.util.UUID.fromString(publicId)).orElseThrow(ConversationService::notFound);
    }

    private static final java.util.regex.Pattern WEB_ID =
            java.util.regex.Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private static BusinessException notFound() {
        return new BusinessException(HttpStatus.NOT_FOUND, "Conversa não encontrada.");
    }

    /**
     * Histórico desde o último /reiniciar-conversa, em ordem cronológica. Sem os comentários (/apenas-comentario).
     * Conversa compartilhada: cada mensagem de usuário vai com o nome de quem escreveu.
     */
    @Transactional(readOnly = true)
    public List<HistoryItem> history(AgentConversation c) {
        List<ConversationMessage> recent = messages.findByConversationIdAndCreatedAtAfterAndRoleInOrderByCreatedAtDesc(
                c.getConversationId(), c.getContextSince(), List.of("user", "assistant"), PageRequest.of(0, HISTORY_LIMIT));
        Map<String, String> nomes = c.isShared()
                ? usuarios.nomes(recent.stream().map(ConversationMessage::getAuthor).filter(Objects::nonNull).toList())
                : Map.of();
        List<HistoryItem> out = new ArrayList<>(recent.size());
        for (ConversationMessage m : recent) {
            String content = m.getContent();
            if (c.isShared() && "user".equals(m.getRole())) content = falando(nomes.getOrDefault(m.getAuthor(), "Usuário"), content);
            out.add(new HistoryItem(m.getRole(), content));
        }
        Collections.reverse(out);
        return out;
    }

    /** Como a fala de alguém aparece para o agente numa conversa compartilhada. */
    static String falando(String nome, String texto) {
        return "[" + nome.replaceAll("[\\[\\]\\r\\n]", " ").strip() + "]: " + texto;
    }

    /** Últimas mensagens (para o chat do painel), em ordem cronológica, com os comentários. */
    @Transactional(readOnly = true)
    public List<ConversationMessage> recent(String conversationId, int limit) {
        List<ConversationMessage> list = new ArrayList<>(messages.findByConversationIdOrderByCreatedAtDesc(
                conversationId, PageRequest.of(0, Math.min(Math.max(limit, 1), 200))));
        Collections.reverse(list);
        return list;
    }

    public Optional<ModelCatalog.Choice> fallback() {
        return fallback;
    }
}
