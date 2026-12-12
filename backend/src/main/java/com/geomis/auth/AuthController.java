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

    public record CodeRequest(@NotBlank @Email @Size(max = 255) String email) {}
    public record VerifyRequest(@NotBlank @Email @Size(max = 255) String email,
                                @NotBlank @Pattern(regexp = "\\d{6}") String code,
                                boolean remember) {}
    public record CodeResponse(String sentTo, int expiresInMinutes) {}
    public record LoginResponse(String token, OffsetDateTime expiresAt) {}
    public record SessionDto(String id, String userAgent, OffsetDateTime createdAt,
                             OffsetDateTime expiresAt, boolean current) {}

    private final LoginService login;

    public AuthController(LoginService login) {
        this.login = login;
    }

    /** Resposta idêntica para qualquer e-mail: não revela quem tem acesso. */
    @PostMapping("/auth/request-code")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CodeResponse requestCode(@Valid @RequestBody CodeRequest req) {
        login.requestCode(req.email());
        return new CodeResponse(OtpCodes.mask(req.email()), LoginService.CODE_TTL_MIN);
    }

    @PostMapping("/auth/verify-code")
    public LoginResponse verify(@Valid @RequestBody VerifyRequest req,
                                @RequestHeader(value = "User-Agent", required = false) String ua) {
        LoginService.Session s = login.verify(req.email(), req.code(), req.remember(), ua);
        return new LoginResponse(s.token(), s.expiresAt());
    }

    public record HmlRequest(@NotBlank @Size(max = 1000) String ticket) {}

    /** Só na homologação: entrada pelo link assinado pela produção (404 em produção). */
    @PostMapping("/auth/hml-sso")
    public LoginResponse hmlSso(@Valid @RequestBody HmlRequest req,
                                @RequestHeader(value = "User-Agent", required = false) String ua) {
        LoginService.Session s = login.enterHml(req.ticket(), ua);
        return new LoginResponse(s.token(), s.expiresAt());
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

    @GetMapping("/api/me")
    public Map<String, String> me(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("email", jwt.getSubject());
    }
}
