package com.geomis.auth;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Senha de acesso (REGRAS.md 10.4): o login pede e-mail + senha e depois o código enviado por e-mail.
 * BCrypt (custo 12). Senha inicial do admin e senha temporária dada pelo admin obrigam a troca no próximo acesso
 * ({@link SenhaObrigatoriaFilter}).
 */
@Service
public class SenhaService {
    private static final Logger log = LoggerFactory.getLogger(SenhaService.class);

    /** Só vale até o primeiro acesso: antes de trocar, o painel não deixa fazer nada. */
    static final String SENHA_INICIAL_ADMIN = "@admin123";
    static final int MIN = 10;
    /** BCrypt só usa os primeiros 72 bytes: acima disso o resto seria ignorado sem aviso. */
    static final int MAX_BYTES = 72;
    private static final Set<String> FRACAS = Set.of(
            "1234567890", "0123456789", "12345678910", "senha12345", "password12", "qwertyuiop", "abcdefghij",
            "admin12345", "@admin1234", "geomis1234", "1111111111", "senhasenha", "mudar12345");

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(12);
    /** Conferido quando o e-mail não tem senha: o tempo de resposta não revela se a conta existe. */
    private static final String HASH_FALSO = BCRYPT.encode("geomis-sem-senha-" + System.nanoTime());

    private final JdbcTemplate jdbc;
    private final GeomisProperties props;

    public SenhaService(JdbcTemplate jdbc, GeomisProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    /** Todo admin (ALLOWED_EMAILS) sem senha recebe a inicial, com troca obrigatória. */
    @EventListener(ApplicationReadyEvent.class)
    public void semearAdmins() {
        for (String email : props.allowedEmailSet()) {
            int n = jdbc.update("INSERT INTO user_password (email, hash, trocar) VALUES (?, ?, true) ON CONFLICT (email) DO NOTHING",
                    email, BCRYPT.encode(SENHA_INICIAL_ADMIN));
            if (n > 0) log.info("Admin sem senha recebeu a senha inicial (troca obrigatória no primeiro acesso)");
        }
    }

    /** Confere a senha. Sem senha cadastrada = falso (com o mesmo custo de tempo). */
    public boolean confere(String rawEmail, String senha) {
        String email = norm(rawEmail);
        List<String> h = jdbc.queryForList("SELECT hash FROM user_password WHERE email = ?", String.class, email);
        if (senha == null || senha.isEmpty() || bytes(senha) > MAX_BYTES) {
            BCRYPT.matches("x", HASH_FALSO);
            return false;
        }
        if (h.isEmpty()) {
            BCRYPT.matches(senha, HASH_FALSO);
            return false;
        }
        return BCRYPT.matches(senha, h.getFirst());
    }

    public boolean precisaTrocar(String rawEmail) {
        List<Boolean> t = jdbc.queryForList("SELECT trocar FROM user_password WHERE email = ?", Boolean.class, norm(rawEmail));
        return !t.isEmpty() && Boolean.TRUE.equals(t.getFirst());
    }

    public boolean temSenha(String rawEmail) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM user_password WHERE email = ?", Integer.class, norm(rawEmail));
        return n != null && n > 0;
    }

    /** O próprio usuário troca: confere a atual e valida a nova. */
    @Transactional
    public void trocar(String rawEmail, String atual, String nova) {
        String email = norm(rawEmail);
        if (!confere(email, atual)) throw new BusinessException(HttpStatus.BAD_REQUEST, "A senha atual não confere.");
        if (nova != null && nova.equals(atual)) throw new BusinessException("A nova senha precisa ser diferente da atual.");
        validar(email, nova);
        gravar(email, nova, false);
    }

    /** O admin define uma senha temporária para um usuário (cadastro ou "esqueci"): troca obrigatória. */
    @Transactional
    public void temporaria(String rawEmail, String senha) {
        String email = norm(rawEmail);
        validar(email, senha);
        gravar(email, senha, true);
    }

    @Transactional
    public void remover(String rawEmail) {
        jdbc.update("DELETE FROM user_password WHERE email = ?", norm(rawEmail));
    }

    public static void validar(String email, String senha) {
        if (senha == null || senha.length() < MIN) throw new BusinessException("A senha precisa ter pelo menos " + MIN + " caracteres.");
        if (bytes(senha) > MAX_BYTES) throw new BusinessException("A senha passa do tamanho máximo (72 bytes).");
        String l = senha.toLowerCase(Locale.ROOT);
        if (l.equals(SENHA_INICIAL_ADMIN) || FRACAS.contains(l)) throw new BusinessException("Essa senha é fácil de adivinhar. Escolha outra.");
        if (senha.chars().distinct().count() < 4) throw new BusinessException("Use mais variedade de caracteres na senha.");
        String local = email.contains("@") ? email.substring(0, email.indexOf('@')) : email;
        if (local.length() >= 4 && l.contains(local)) throw new BusinessException("A senha não pode conter o seu e-mail.");
    }

    private void gravar(String email, String senha, boolean trocar) {
        jdbc.update("""
                INSERT INTO user_password (email, hash, trocar, atualizada_em) VALUES (?, ?, ?, now())
                ON CONFLICT (email) DO UPDATE SET hash = EXCLUDED.hash, trocar = EXCLUDED.trocar, atualizada_em = now()""",
                email, BCRYPT.encode(senha), trocar);
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String norm(String email) {
        return OtpCodes.normalizeEmail(email);
    }
}
