package com.geomis.auth;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import com.geomis.evolucao.EvolucaoProperties;
import com.geomis.evolucao.HmlTicket;
import com.geomis.usuarios.UsuarioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Login sem senha: código de 6 dígitos por e-mail. Ver REGRAS.md, seção 10.4.
 */
@Service
public class LoginService {
    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    static final int CODE_TTL_MIN = 10;
    static final int MAX_ATTEMPTS_PER_CODE = 5;
    static final int MAX_CODES_PER_WINDOW = 3;
    static final Duration CODE_WINDOW = Duration.ofMinutes(15);
    static final Duration SESSION_SHORT = Duration.ofHours(12);
    static final Duration SESSION_REMEMBER = Duration.ofDays(30);

    public record Session(String token, OffsetDateTime expiresAt) {}

    private final LoginCodeRepository codes;
    private final AuthSessionRepository sessions;
    private final LoginMailer mailer;
    private final JwtEncoder jwtEncoder;
    private final OtpCodes otp;
    /** Admin (ALLOWED_EMAILS) ou usuário cadastrado e ativo (REGRAS.md 19). */
    private final UsuarioService usuarios;
    /** Só na homologação (HML_SSO_PUBLIC_KEY): confere a entrada assinada pela produção. */
    private final HmlTicket.Verifier hml;
    private final Clock clock = Clock.systemUTC();
    // Falhas de verificação por e-mail: 5 em 15 min bloqueiam por 15 min
    private final LoginRateLimiter limiter = new LoginRateLimiter(5, Duration.ofMinutes(15), Clock.systemUTC());

    public LoginService(LoginCodeRepository codes, AuthSessionRepository sessions, LoginMailer mailer,
                        JwtEncoder jwtEncoder, GeomisProperties props, EvolucaoProperties evolucao,
                        UsuarioService usuarios) {
        this.codes = codes;
        this.sessions = sessions;
        this.mailer = mailer;
        this.jwtEncoder = jwtEncoder;
        this.otp = new OtpCodes(props.otpSecret());
        this.usuarios = usuarios;
        String pub = evolucao.hmlSsoPublicKey();
        this.hml = pub == null || pub.isBlank() ? null : new HmlTicket.Verifier(pub, clock);
    }

    /**
     * Sempre "dá certo" para quem chama: a resposta é a mesma para e-mail autorizado ou não,
     * para não revelar quem tem acesso.
     */
    @Transactional
    public void requestCode(String rawEmail) {
        String email = OtpCodes.normalizeEmail(rawEmail);
        if (!usuarios.podeEntrar(email)) {
            log.warn("Pedido de código para e-mail não autorizado");
            return;
        }
        if (limiter.isBlocked(email)) return;

        OffsetDateTime now = OffsetDateTime.now(clock);
        if (codes.countByEmailAndCreatedAtAfter(email, now.minus(CODE_WINDOW)) >= MAX_CODES_PER_WINDOW) {
            log.warn("Limite de códigos por janela atingido");
            return;
        }
        String code = OtpCodes.newCode();
        codes.save(new LoginCode(email, otp.hash(email, code), now.plusMinutes(CODE_TTL_MIN)));
        mailer.sendCode(email, code, CODE_TTL_MIN);
    }

    // noRollbackFor: a tentativa errada precisa ficar gravada mesmo com a exceção
    @Transactional(noRollbackFor = BusinessException.class)
    public Session verify(String rawEmail, String code, boolean remember, String userAgent) {
        String email = OtpCodes.normalizeEmail(rawEmail);
        if (limiter.isBlocked(email)) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas tentativas. Aguarde alguns minutos.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);

        Optional<LoginCode> latest = usuarios.podeEntrar(email)
                ? codes.findFirstByEmailOrderByCreatedAtDesc(email)
                : Optional.empty();

        LoginCode lc = latest.filter(c -> c.usable(now, MAX_ATTEMPTS_PER_CODE)).orElse(null);
        if (lc == null || !otp.matches(email, code, lc.getCodeHash())) {
            if (lc != null) lc.registerFailure();
            limiter.recordFailure(email);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "Código inválido ou expirado.");
        }

        lc.markUsed(now);
        limiter.reset(email);

        return openSession(email, remember, userAgent);
    }

    /** Homologação: entrada pelo ticket da produção (REGRAS.md 18.4). Desligado fora da homologação. */
    @Transactional
    public Session enterHml(String ticket, String userAgent) {
        if (hml == null) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado.");
        String email = hml.verify(ticket).map(OtpCodes::normalizeEmail).filter(usuarios::podeEntrar)
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "Link de entrada inválido ou expirado."));
        return openSession(email, false, userAgent);
    }

    private Session openSession(String email, boolean remember, String userAgent) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Duration ttl = remember ? SESSION_REMEMBER : SESSION_SHORT;
        OffsetDateTime exp = now.plus(ttl);
        String jti = UUID.randomUUID().toString();
        String ua = userAgent == null ? null : userAgent.substring(0, Math.min(userAgent.length(), 250));
        sessions.save(new AuthSession(jti, email, ua, exp));

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("geomis")
                .subject(email)
                .id(jti)
                .issuedAt(now.toInstant())
                .expiresAt(exp.toInstant())
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new Session(token, exp);
    }

    @Transactional
    public void logout(String jti) {
        sessions.findById(jti).ifPresent(s -> s.revoke(OffsetDateTime.now(clock)));
    }

    @Transactional
    public int logoutEverywhere(String email) {
        return sessions.revokeAll(email, OffsetDateTime.now(clock));
    }

    public List<AuthSession> activeSessions(String email) {
        return sessions.findByEmailAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(email, OffsetDateTime.now(clock));
    }

    /** Usado na validação de todo JWT: sessão precisa existir e não estar revogada. */
    public boolean isSessionActive(String jti) {
        // Também confere o usuário: bloqueado ou removido (ou tirado de ALLOWED_EMAILS) perde o acesso na hora
        return jti != null && sessions.findById(jti)
                .filter(s -> s.active(OffsetDateTime.now(clock)))
                .map(s -> usuarios.podeEntrar(s.getEmail()))
                .orElse(false);
    }

    /** Limpeza diária dos códigos antigos. */
    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purgeOldCodes() {
        codes.deleteOlderThan(OffsetDateTime.now(clock).minusDays(1));
    }
}
