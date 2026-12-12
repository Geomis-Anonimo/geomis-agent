package com.geomis.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@RestController
public class AuthController {

    public record CodeRequest(@NotBlank @Email @Size(max = 255) String email,
                              @NotBlank @Size(max = 200) String password,
                              @Size(max = CaptchaVerifier.MAX_TOKEN) String captcha) {}
    public record TrocaSenha(@NotBlank @Size(max = 200) String atual, @NotBlank @Size(max = 200) String nova) {}
    public record VerifyRequest(@NotBlank @Email @Size(max = 255) String email,
                                @NotBlank @Pattern(regexp = "\\d{6}") String code,
                                boolean remember) {}
    public record CodeResponse(String sentTo, int expiresInMinutes) {}
    public record LoginResponse(String token, OffsetDateTime expiresAt) {}
    public record SessionDto(String id, String userAgent, OffsetDateTime createdAt,
                             OffsetDateTime expiresAt, boolean current) {}

    private final LoginService login;
    private final SenhaService senhas;

    public AuthController(LoginService login, SenhaService senhas) {
        this.login = login;
        this.senhas = senhas;
    }

    /** E-mail + senha; erro idêntico para e-mail sem acesso ou senha errada (não revela quem tem acesso). */
    @PostMapping("/auth/request-code")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CodeResponse requestCode(@Valid @RequestBody CodeRequest req,
                                    @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                    @RequestHeader(value = "User-Agent", required = false) String ua) {
        login.requestCode(req.email(), req.password(), req.captcha(), origem(ip, ua));
        return new CodeResponse(OtpCodes.mask(req.email()), LoginService.CODE_TTL_MIN);
    }

    @PostMapping("/auth/verify-code")
    public LoginResponse verify(@Valid @RequestBody VerifyRequest req,
                                @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                @RequestHeader(value = "User-Agent", required = false) String ua) {
        LoginService.Session s = login.verify(req.email(), req.code(), req.remember(), origem(ip, ua));
        return new LoginResponse(s.token(), s.expiresAt());
    }

    /**
     * IP (X-Client-IP, posto pelo BFF; só o BFF chama /auth, com o X-Service-Token) e aparelho, para o aviso de
     * tentativa errada. Só aceita formato de IP; o User-Agent vai cortado e sem quebras de linha.
     */
    static LoginService.Origem origem(String ip, String ua) {
        String i = ip != null && ip.matches("[0-9A-Fa-f:.]{2,45}") ? ip : null;
        String u = ua == null ? null : ua.replaceAll("[\\r\\n\\t]", " ").strip();
        if (u != null && u.length() > 200) u = u.substring(0, 200);
        return new LoginService.Origem(i, u == null || u.isEmpty() ? null : u);
    }

    public record HmlRequest(@NotBlank @Size(max = 1000) String ticket) {}

    /** Só na homologação: entrada pelo link assinado pela produção (404 em produção). */
    @PostMapping("/auth/hml-sso")
    public LoginResponse hmlSso(@Valid @RequestBody HmlRequest req,
                                @RequestHeader(value = "User-Agent", required = false) String ua) {
        LoginService.Session s = login.enterHml(req.ticket(), ua);
        return new LoginResponse(s.token(), s.expiresAt());
    }

    /** Troca a própria senha. As outras sessões caem (quem tinha a senha antiga perde o acesso). */
    @PutMapping("/api/me/senha")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void trocarSenha(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TrocaSenha req) {
        senhas.trocar(jwt.getSubject(), req.atual(), req.nova());
        login.logoutOthers(jwt.getSubject(), jwt.getId());
    }

    @PostMapping("/api/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal Jwt jwt) {
        login.logout(jwt.getId());
    }

    @PostMapping("/api/sessions/revoke-all")
    public Map<String, Integer> logoutEverywhere(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("revoked", login.logoutEverywhere(jwt.getSubject()));
    }

    @GetMapping("/api/sessions")
    public List<SessionDto> sessions(@AuthenticationPrincipal Jwt jwt) {
        return login.activeSessions(jwt.getSubject()).stream()
                .map(s -> new SessionDto(s.getJti().substring(0, 8), s.getUserAgent(), s.getCreatedAt(),
                        s.getExpiresAt(), s.getJti().equals(jwt.getId())))
                .toList();
    }
}
