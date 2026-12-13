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
 * Login em dois passos: e-mail + senha, depois o código de 6 dígitos enviado por e-mail. Ver REGRAS.md, seção 10.4.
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
    private final SenhaService senhas;
    private final CaptchaVerifier captcha;
    /** Só na homologação (HML_SSO_PUBLIC_KEY): confere a entrada assinada pela produção. */
    private final HmlTicket.Verifier hml;
    private final Clock clock = Clock.systemUTC();
    // Erros de senha ou código por e-mail (REGRAS.md 10.4): 5 erros = 10 min de espera; mais 5 = 30 min (e assim por diante)
    static final List<Duration> ESPERAS = List.of(Duration.ofMinutes(10), Duration.ofMinutes(30));
    private final LoginRateLimiter limiter = new LoginRateLimiter(5, ESPERAS, Clock.systemUTC());
    // Aviso por e-mail de tentativa errada: no máximo 1 a cada 10 min por conta (o de bloqueio sempre vai)
    static final Duration AVISO_INTERVALO = Duration.ofMinutes(10);
    private static final java.time.ZoneId FUSO = java.time.ZoneId.of("America/Sao_Paulo");
    private static final java.time.format.DateTimeFormatter QUANDO = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private final java.util.Map<String, java.time.Instant> ultimoAviso = new java.util.concurrent.ConcurrentHashMap<>();

    /** De onde veio a tentativa (o BFF manda o IP do navegador e o User-Agent). */
    public record Origem(String ip, String userAgent) {
        public static final Origem DESCONHECIDA = new Origem(null, null);
    }

    public LoginService(LoginCodeRepository codes, AuthSessionRepository sessions, LoginMailer mailer,
                        JwtEncoder jwtEncoder, GeomisProperties props, EvolucaoProperties evolucao,
                        UsuarioService usuarios, SenhaService senhas, CaptchaVerifier captcha) {
        this.senhas = senhas;
        this.captcha = captcha;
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
     * 1º passo: confere e-mail + senha e manda o código. E-mail sem acesso, sem senha ou senha errada dão a mesma
     * resposta (e o mesmo tempo, ver SenhaService.confere): não revela quem tem acesso.
     * Erros contam no mesmo limite do código: 5 erros = 10 min de espera; mais 5 = 30 min.
     */
    @Transactional
    public void requestCode(String rawEmail, String senha, String captchaToken, Origem origem) {
        String email = OtpCodes.normalizeEmail(rawEmail);
        bloqueado(email);
        // Captcha antes da senha: bot nem chega a testar senha. Não conta como erro do e-mail (senão qualquer um
        // travaria a conta de outra pessoa mandando lixo) e não avisa ninguém.
        if (!captcha.confere(captchaToken, origem.ip())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Confirme que você não é um robô e tente de novo.");
        }
        boolean ok = senhas.confere(email, senha) && usuarios.podeEntrar(email);
        if (!ok) {
            log.warn("Login recusado: e-mail ou senha inválidos");
            falhou(email, "senha errada", origem);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "E-mail ou senha inválidos.");
        }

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
    public Session verify(String rawEmail, String code, boolean remember, Origem origem) {
        String userAgent = origem.userAgent();
        String email = OtpCodes.normalizeEmail(rawEmail);
        bloqueado(email);
        OffsetDateTime now = OffsetDateTime.now(clock);

        Optional<LoginCode> latest = usuarios.podeEntrar(email)
                ? codes.findFirstByEmailOrderByCreatedAtDesc(email)
                : Optional.empty();

        LoginCode lc = latest.filter(c -> c.usable(now, MAX_ATTEMPTS_PER_CODE)).orElse(null);
        if (lc == null || !otp.matches(email, code, lc.getCodeHash())) {
            if (lc != null) lc.registerFailure();
            falhou(email, "código errado ou expirado", origem);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "Código inválido ou expirado.");
        }

        lc.markUsed(now);
        limiter.reset(email);

        return openSession(email, remember, userAgent);
    }

    /**
     * Conta o erro, avisa o dono da conta por e-mail (só se a conta existe; no máximo 1 aviso a cada 10 min,
     * mas o de bloqueio sempre vai) e, se este erro bloqueou, já responde 429 com o tempo de espera.
     */
    private void falhou(String email, String oQue, Origem origem) {
        limiter.recordFailure(email);
        var bloqueio = limiter.restante(email);
        if (usuarios.podeEntrar(email)) {
            java.time.Instant agora = clock.instant();
            java.time.Instant ultimo = ultimoAviso.get(email);
            if (bloqueio.isPresent() || ultimo == null || ultimo.plus(AVISO_INTERVALO).isBefore(agora)) {
                ultimoAviso.put(email, agora);
                mailer.sendAlert(email, oQue, QUANDO.format(agora.atZone(FUSO)) + " (horário de Brasília)",
                        origem.ip() == null ? "desconhecido" : origem.ip(),
                        origem.userAgent() == null ? "desconhecido" : origem.userAgent(),
                        bloqueio.map(LoginRateLimiter::minutos).orElse(null));
            }
        }
        bloqueado(email);
    }

    /** Mensagem do bloqueio: genérica de propósito, não diz quanto falta nem quantas tentativas há. */
    static final String BLOQUEADO = "Muitas tentativas erradas. Tente de novo mais tarde.";

    /** Bloqueado por erros demais: 429 genérico (o tempo restante só vai no e-mail de aviso ao dono da conta). */
    private void bloqueado(String email) {
        if (limiter.restante(email).isPresent()) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, BLOQUEADO);
        }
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
    public int logoutOthers(String email, String keepJti) {
        return sessions.revokeOthers(email, keepJti, OffsetDateTime.now(clock));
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
