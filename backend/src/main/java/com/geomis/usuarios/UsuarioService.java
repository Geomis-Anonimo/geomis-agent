package com.geomis.usuarios;

import com.geomis.auth.AuthSessionRepository;
import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * Usuários (REGRAS.md 19). Admin = e-mail em ALLOWED_EMAILS: cadastra, bloqueia e remove usuários.
 * Usuário cadastrado entra com o mesmo login por código e tem o próprio espaço de dados.
 */
@Service
public class UsuarioService {
    private static final Logger log = LoggerFactory.getLogger(UsuarioService.class);

    /** Saiu (bloqueado ou removido): o WhatsApp dele é desligado. removido = os dados foram apagados. */
    public record UsuarioSaiu(String email, boolean removido) {}

    public record Pessoa(String email, String nome, boolean admin) {}

    /**
     * Tabelas com dados do usuário, na ordem de remoção (filhas antes das mães).
     * Ao criar uma tabela com dono, inclua aqui (o teste confere com a V13).
     */
    static final List<String> TABELAS_DO_USUARIO = List.of(
            "monitor_alert", "monitor_rule", "tool_event", "tool_approval", "tool_permission", "mcp_server",
            "tarefa", "projeto", "squad", "empresa", "lembrete", "doc_node", "doc_versao", "site", "notification_rule",
            "push_subscription", "agent_write_target", "agent_scheduled_message", "whatsapp_group", "app_setting",
            "notificacao", "fin_transacao", "fin_fatura", "fin_investimento", "fin_conta", "fin_conexao", "fin_credencial");

    private final AppUserRepository users;
    private final AuthSessionRepository sessions;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final GeomisProperties props;

    public UsuarioService(AppUserRepository users, AuthSessionRepository sessions, JdbcTemplate jdbc,
                          ApplicationEventPublisher events, GeomisProperties props) {
        this.users = users;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.events = events;
        this.props = props;
    }

    public boolean isAdmin(String email) {
        return email != null && props.allowedEmailSet().contains(email.toLowerCase(Locale.ROOT));
    }

    /** O admin "principal" (1º de ALLOWED_EMAILS): dono do WhatsApp principal (EVOLUTION_INSTANCE). */
    public String adminPrincipal() {
        return Admins.primeiro(props.allowedEmails());
    }

    /** Pode entrar: admin ou usuário cadastrado e ativo. */
    @Transactional(readOnly = true)
    public boolean podeEntrar(String email) {
        if (email == null) return false;
        String e = email.toLowerCase(Locale.ROOT);
        return isAdmin(e) || users.findByEmail(e).map(AppUser::isAtivo).orElse(false);
    }

    @Transactional(readOnly = true)
    public Optional<AppUser> buscar(String email) {
        return email == null ? Optional.empty() : users.findByEmail(email.toLowerCase(Locale.ROOT));
    }

    /** Nome para mostrar (autor das mensagens, compartilhamento). Sem cadastro: a parte antes do @. */
    @Transactional(readOnly = true)
    public String nome(String email) {
        if (email == null) return "Usuário removido";
        return users.findByEmail(email).map(AppUser::getNome).orElseGet(() -> nomePadrao(email));
    }

    /** Nomes de vários e-mails de uma vez (lista de mensagens). */
    @Transactional(readOnly = true)
    public Map<String, String> nomes(Collection<String> emails) {
        Map<String, String> out = new HashMap<>();
        for (String e : new HashSet<>(emails)) if (e != null) out.put(e, nome(e));
        return out;
    }

    /** Diretório para compartilhar conversas: todos que podem entrar (sem dados de ninguém). */
    @Transactional(readOnly = true)
    public List<Pessoa> diretorio() {
        Map<String, Pessoa> out = new TreeMap<>();
        for (String a : props.allowedEmailSet()) out.put(a, new Pessoa(a, nome(a), true));
        for (AppUser u : users.findAllByOrderByNomeAsc()) {
            if (u.isAtivo() && !isAdmin(u.getEmail())) out.put(u.getEmail(), new Pessoa(u.getEmail(), u.getNome(), false));
        }
        return out.values().stream().sorted(Comparator.comparing(Pessoa::nome, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    @Transactional(readOnly = true)
    public List<AppUser> listar() {
        return users.findAllByOrderByNomeAsc().stream().filter(u -> !isAdmin(u.getEmail())).toList();
    }

    @Transactional
    public AppUser criar(String rawEmail, String nome, String admin) {
        String email = normalizar(rawEmail);
        if (isAdmin(email)) throw new BusinessException("Esse e-mail já é admin.");
        if (users.findByEmail(email).isPresent()) throw new BusinessException("Esse e-mail já está cadastrado.");
        return users.save(new AppUser(email, nomeValido(nome, email), admin));
    }

    @Transactional
    public AppUser renomear(long id, String nome) {
        AppUser u = usuario(id);
        u.setNome(nomeValido(nome, u.getEmail()));
        return u;
    }

    /** Derruba todas as sessões do usuário (ex.: o admin deu uma senha temporária). */
    @Transactional
    public void revogarSessoes(String email) {
        sessions.revokeAll(email, OffsetDateTime.now());
    }

    /** E-mail do usuário cadastrado (404 se não existe; o admin não é alterado por aqui). */
    @Transactional(readOnly = true)
    public String emailDe(long id) {
        return usuario(id).getEmail();
    }

    /** O próprio usuário (inclusive o admin) troca o nome que aparece para os outros. */
    @Transactional
    public void meuNome(String email, String nome) {
        AppUser u = users.findByEmail(email).orElseGet(() -> users.save(new AppUser(email, nomePadrao(email), email)));
        u.setNome(nomeValido(nome, email));
    }

    /** Bloqueia (as sessões caem na hora) ou desbloqueia. */
    @Transactional
    public AppUser ativo(long id, boolean ativo) {
        AppUser u = usuario(id);
        u.setAtivo(ativo);
        if (!ativo) {
            sessions.revokeAll(u.getEmail(), OffsetDateTime.now());
            events.publishEvent(new UsuarioSaiu(u.getEmail(), false));
        }
        return u;
    }

    /** "Usar a chave de API do admin" até a data (null = tira). Nunca vale para a assinatura do admin. */
    @Transactional
    public AppUser chaveAdmin(long id, OffsetDateTime ate) {
        AppUser u = usuario(id);
        if (ate != null && ate.isBefore(OffsetDateTime.now())) throw new BusinessException("A data precisa ser no futuro.");
        if (ate != null && ate.isAfter(OffsetDateTime.now().plusDays(366))) throw new BusinessException("No máximo 1 ano.");
        u.setChaveAdminAte(ate);
        return u;
    }

    /** Remove o usuário e TODOS os dados dele (as mensagens dele em conversas de outros ficam, sem nome). */
    @Transactional
    public void remover(long id) {
        AppUser u = usuario(id);
        String email = u.getEmail();
        events.publishEvent(new UsuarioSaiu(email, true)); // desliga o WhatsApp antes de apagar a instância
        for (String t : TABELAS_DO_USUARIO) jdbc.update("DELETE FROM " + t + " WHERE owner = ?", email);
        jdbc.update("DELETE FROM conversation_message WHERE conversation_id IN "
                + "(SELECT conversation_id FROM agent_conversation WHERE owner = ?)", email);
        jdbc.update("DELETE FROM agent_conversation WHERE owner = ?", email);
        jdbc.update("DELETE FROM agent_conversation_share WHERE email = ?", email);
        jdbc.update("DELETE FROM agent_conversation_usuario WHERE email = ?", email);
        jdbc.update("DELETE FROM agent_attachment WHERE owner = ?", email);
        jdbc.update("DELETE FROM agent_image WHERE owner = ?", email);
        jdbc.update("DELETE FROM ai_credential WHERE owner = ?", email);
        jdbc.update("DELETE FROM whatsapp_instancia WHERE owner = ?", email);
        jdbc.update("DELETE FROM auth_session WHERE email = ?", email);
        jdbc.update("DELETE FROM login_code WHERE email = ?", email);
        jdbc.update("DELETE FROM sugestao WHERE autor = ?", email);
        jdbc.update("DELETE FROM user_password WHERE email = ?", email);
        users.delete(u);
        log.info("Usuário #{} removido com os dados", id);
    }

    private AppUser usuario(long id) {
        AppUser u = users.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));
        if (isAdmin(u.getEmail())) throw new BusinessException("O admin não é alterado por aqui.");
        return u;
    }

    static String normalizar(String raw) {
        String e = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (!e.matches("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$") || e.length() > 255) {
            throw new BusinessException("E-mail inválido.");
        }
        return e;
    }

    static String nomeValido(String nome, String email) {
        String n = nome == null ? "" : nome.replaceAll("[\\p{Cntrl}]", "").strip();
        if (n.isEmpty()) return nomePadrao(email);
        return n.length() > 120 ? n.substring(0, 120) : n;
    }

    static String nomePadrao(String email) {
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email;
    }
}
