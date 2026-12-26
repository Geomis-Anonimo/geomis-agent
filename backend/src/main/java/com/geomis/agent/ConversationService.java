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
    private final ConversationUsuarioRepository estados;
    private final UsuarioService usuarios;
    private final AgentDefaultRepository defaults;
    private final ModelCatalog.Choice defaultChoice;
    private final Optional<ModelCatalog.Choice> fallback;
    private final ExclusaoDeConversa exclusao;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public ConversationService(AgentConversationRepository conversations, ConversationMessageRepository messages,
                               ConversationShareRepository shares, UsuarioService usuarios, AgentDefaultRepository defaults,
                               GeomisProperties props, ExclusaoDeConversa exclusao,
                               org.springframework.jdbc.core.JdbcTemplate jdbc,
                               ConversationUsuarioRepository estados) {
        this.estados = estados;
        this.exclusao = exclusao;
        this.jdbc = jdbc;
        this.defaults = defaults;
        this.conversations = conversations;
        this.messages = messages;
        this.shares = shares;
        this.usuarios = usuarios;
        this.defaultChoice = ModelCatalog.resolve(props.agentDefaultModel())
                .orElse(ModelCatalog.resolve("sonnet").orElseThrow());
        this.fallback = ModelCatalog.resolve(props.agentFallbackModel());
    }

    /** Padrão de modelo + esforço de um dono (Configurações → Modelo). Só o e-mail do usuário atual chega aqui. */
    public record Padrao(ModelCatalog.Choice choice, String effort) {}

    @Transactional(readOnly = true)
    public Optional<Padrao> padrao(String owner) {
        return defaults.findById(owner).flatMap(d -> ModelCatalog.resolve(d.getModelAlias())
                .map(ch -> new Padrao(ch, validEffort(d.getEffort(), ch))));
    }

    /** Padrão do servidor (AGENT_DEFAULT_MODEL), sem esforço: último recurso quando o dono não escolheu nada. */
    public Padrao padraoDoServidor() {
        return new Padrao(defaultChoice, null);
    }

    /** O esforço salvo só vale se o modelo ainda o aceita; senão, o mais próximo. */
    private static String validEffort(String effort, ModelCatalog.Choice ch) {
        return effort == null ? null : ModelCatalog.nearestEffort(effort, ModelCatalog.supportedEfforts(ch.provider(), ch.model()));
    }

    /** Conversa pelo id interno. Nova (WhatsApp): o dono é o usuário atual e vale o padrão dele (senão AGENT_DEFAULT_MODEL). */
    @Transactional
    public AgentConversation getOrCreate(String conversationId) {
        return conversations.findById(conversationId).orElseGet(() -> {
            String owner = Atual.email();
            Optional<Padrao> pad = padrao(owner);
            AgentConversation c = new AgentConversation(conversationId, pad.map(Padrao::choice).orElse(defaultChoice), owner);
            pad.map(Padrao::effort).ifPresent(c::setEffort);
            return conversations.save(c);
        });
    }

    /** Ao salvar o padrão, a conversa vazia do dono (ainda sem mensagem) passa a usá-lo; as com mensagem não mudam. */
    @Transactional
    public void aplicarPadraoNaVazia(String owner) {
        Optional<Padrao> pad = padrao(owner);
        if (pad.isEmpty()) return;
        conversations.vaziaDoDono(owner).ifPresent(c -> {
            c.apply(pad.get().choice());
            c.setEffort(pad.get().effort());
        });
    }

    /** Esforço da conversa. Quem chama já conferiu que o modelo da conversa o aceita (ModeloService). */
    @Transactional
    public AgentConversation setEffort(String conversationId, String effort) {
        AgentConversation c = getOrCreate(conversationId);
        c.setEffort(effort);
        return conversations.save(c);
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
        // conversa excluída enquanto a resposta era gerada: nada é gravado (não sobra mensagem órfã)
        conversations.findById(conversationId).ifPresent(c -> {
            messages.save(new ConversationMessage(conversationId, role, content, provider, model, author));
            c.messageAdded(role, content); // título: só de "user"
            // nova fala traz a conversa arquivada de volta, só para quem falou (ex.: o dono, no WhatsApp)
            if ("user".equals(role)) desarquivar(conversationId, author == null ? c.getOwner() : author);
        });
    }

    /** Resposta do agente (ou do sistema, ex.: aprovação) na conversa. */
    @Transactional
    public void append(String conversationId, String role, String content, String provider, String model) {
        append(conversationId, role, content, provider, model, null);
    }

    /** Guarda as etapas (JSON) na última resposta do agente desta conversa (REGRAS.md 11.5). */
    @Transactional
    public void guardarEtapas(String conversationId, String json) {
        messages.findFirstByConversationIdAndRoleOrderByIdDesc(conversationId, "assistant").ifPresent(m -> m.setSteps(json));
    }

    // ---------- conversas do painel (Recentes) ----------

    /**
     * Recentes do usuário: as dele (do app e do WhatsApp), as compartilhadas com ele e as públicas.
     * Conversas vazias não entram.
     */
    @Transactional(readOnly = true)
    public List<AgentConversation> webRecent(String email, int limit) {
        return conversations.recentes(email, PageRequest.of(0, Math.min(Math.max(limit, 1), 500)));
    }

    /**
     * Conversa nova. Reaproveita uma vazia, se houver. Modelo e esforço: o padrão do dono (Configurações);
     * sem padrão, os da última conversa usada; sem nada disso, AGENT_DEFAULT_MODEL (REGRAS.md 11.2).
     */
    @Transactional
    public AgentConversation webCreate(String owner) {
        Optional<AgentConversation> empty = conversations.vaziaDoDono(owner);
        if (empty.isPresent()) return empty.get(); // a escolha feita nela (se houve) fica
        Padrao p = padraoEfetivo(owner);
        return conversations.save(AgentConversation.web(owner, p.choice(), p.effort()));
    }

    /** O que uma conversa nova do dono usa: o padrão dele, senão o da última conversa usada, senão AGENT_DEFAULT_MODEL. */
    @Transactional(readOnly = true)
    public Padrao padraoEfetivo(String owner) {
        Optional<Padrao> pad = padrao(owner);
        if (pad.isPresent()) return pad.get();
        Optional<AgentConversation> last = conversations.findFirstByOwnerOrderByUpdatedAtDesc(owner);
        for (AgentConversation c : last.stream().toList()) {
            Optional<ModelCatalog.Choice> ch = ModelCatalog.resolve(c.getModelAlias());
            if (ch.isPresent()) return new Padrao(ch.get(), validEffort(c.getEffort(), ch.get()));
        }
        return padraoDoServidor();
    }

    /** Conversa que o painel abre sem escolha: a mais recente do próprio usuário, ou uma nova. */
    @Transactional
    public AgentConversation webCurrent(String owner) {
        List<AgentConversation> recent = conversations.minhasRecentes(owner, PageRequest.of(0, 1));
        return recent.isEmpty() ? webCreate(owner) : recent.get(0);
    }

    /** Só o dono (excluir de vez, trocar visibilidade). De outro dono = não existe. */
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
        if (estados.existsByConversationIdAndEmailAndSaiuEmIsNotNull(c.getConversationId(), email)) return false;
        return switch (c.getVisibilidade()) {
            case AgentConversation.PUBLICO -> true;
            case AgentConversation.COMPARTILHADO -> shares.existsByConversationIdAndEmail(c.getConversationId(), email);
            default -> false;
        };
    }

    /** Exclusão definitiva da conversa e de tudo ligado a ela. Só o dono. */
    @Transactional
    public void webDelete(String owner, String publicId) {
        exclusao.excluir(webOwned(owner, publicId).getConversationId());
    }

    // ---------- arquivadas e saída (REGRAS.md 11.1): o estado é de cada pessoa ----------

    @Transactional(readOnly = true)
    public List<AgentConversation> webArchived(String email, int limit) {
        return conversations.arquivadas(email, PageRequest.of(0, Math.min(Math.max(limit, 1), 500)));
    }

    /** conversationId → quando a pessoa arquivou. */
    @Transactional(readOnly = true)
    public Map<String, java.time.OffsetDateTime> arquivamentos(String email) {
        Map<String, java.time.OffsetDateTime> out = new HashMap<>();
        for (ConversationUsuario u : estados.findByEmailAndArchivedAtIsNotNull(email)) out.put(u.getConversationId(), u.getArchivedAt());
        return out;
    }

    @Transactional(readOnly = true)
    public boolean isArchived(String conversationId, String email) {
        return estados.existsByConversationIdAndEmailAndArchivedAtIsNotNull(conversationId, email);
    }

    /** Arquiva só para quem pediu (dono ou participante). */
    @Transactional
    public AgentConversation webArchive(String email, String publicId) {
        AgentConversation c = webAccessible(email, publicId);
        arquivar(c, email);
        return c;
    }

    /** Recupera só para quem pediu: volta aos Recentes como antes. */
    @Transactional
    public AgentConversation webRestore(String email, String publicId) {
        AgentConversation c = webAccessible(email, publicId);
        desarquivar(c.getConversationId(), email);
        return c;
    }

    /** "Sair da conversa": o participante deixa de vê-la; nada é apagado. O dono não sai, exclui. */
    @Transactional
    public void webLeave(String email, String publicId) {
        AgentConversation c = webAccessible(email, publicId);
        if (email.equals(c.getOwner())) throw new BusinessException("A conversa é sua: use Arquivar ou Excluir.");
        ConversationUsuario u = estado(c.getConversationId(), email);
        u.sair();
        estados.save(u);
        shares.findByConversationId(c.getConversationId()).stream().filter(s -> s.getEmail().equals(email)).forEach(shares::delete);
        shares.flush();
        if (AgentConversation.COMPARTILHADO.equals(c.getVisibilidade()) && shares.findByConversationId(c.getConversationId()).isEmpty()) {
            c.setVisibilidade(AgentConversation.PRIVADO); // não sobrou ninguém
            conversations.save(c);
        }
    }

    /** /arquivar-conversa: a conversa ativa do chat. Falso se não há o que arquivar (ou não é do usuário). */
    @Transactional
    public boolean archiveChat(String conversationId) {
        String me = Atual.email();
        Optional<AgentConversation> c = conversations.findById(conversationId)
                .filter(x -> me.equals(x.getOwner()) && x.getLastMessageAt() != null && !isArchived(conversationId, me));
        c.ifPresent(x -> arquivar(x, me));
        return c.isPresent();
    }

    private ConversationUsuario estado(String conversationId, String email) {
        return estados.findById(new ConversationUsuario.Key(conversationId, email))
                .orElseGet(() -> new ConversationUsuario(conversationId, email));
    }

    private void arquivar(AgentConversation c, String email) {
        ConversationUsuario u = estado(c.getConversationId(), email);
        u.archive();
        estados.save(u);
        // os chats do WhatsApp do dono ligados a ela voltam para a conversa própria
        if (email.equals(c.getOwner())) jdbc.update("DELETE FROM whatsapp_chat_link WHERE conversation_id = ?", c.getConversationId());
    }

    private void desarquivar(String conversationId, String email) {
        estados.findById(new ConversationUsuario.Key(conversationId, email)).ifPresent(u -> {
            u.restore();
            estados.save(u);
        });
    }

    /** Quantas mensagens a conversa tem (inclui comentários). */
    @Transactional(readOnly = true)
    public long messageCount(String conversationId) {
        return messages.countByConversationId(conversationId);
    }

    /**
     * /excluir-conversa: exclusão definitiva da conversa de um chat do WhatsApp (o mesmo caminho do painel).
     * A próxima mensagem cria uma conversa nova.
     */
    @Transactional
    public void deleteChat(String conversationId) {
        exclusao.excluir(conversationId);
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
        estados.esquecerSaidas(c.getConversationId());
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
