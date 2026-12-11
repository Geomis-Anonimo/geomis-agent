package com.geomis.sites;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Usado só pelo web (Next) para servir os subdomínios dos sites. Exige X-Service-Token
 * (ServiceTokenFilter), mas não JWT de usuário: quem visita um site não está logado no painel.
 * O controle de acesso por site (público/senha/login) é feito aqui.
 */
@RestController
@RequestMapping("/sites-serve")
public class SiteServeController {

    public record ResolveRequest(String slug, String path, String token) {}
    public record PasswordRequest(String slug, String senha) {}
    public record SsoRequest(String slug, String code) {}
    public record TokenDto(boolean ok, String token) {}

    private final SiteService service;

    public SiteServeController(SiteService service) {
        this.service = service;
    }

    @PostMapping("/resolve")
    public SiteService.Resolved resolve(@RequestBody ResolveRequest r) {
        if (r == null || r.slug() == null || r.slug().length() > 40 || (r.path() != null && r.path().length() > 300)) {
            return new SiteService.Resolved(SiteService.Status.NOT_FOUND, null, null, null, null);
        }
        return service.resolve(r.slug(), r.path(), r.token());
    }

    @PostMapping("/password")
    public TokenDto password(@RequestBody PasswordRequest r) {
        if (r == null || r.senha() == null || r.senha().length() > 200) return new TokenDto(false, null);
        return service.loginWithPassword(r.slug(), r.senha()).map(t -> new TokenDto(true, t)).orElse(new TokenDto(false, null));
    }

    @PostMapping("/sso")
    public TokenDto sso(@RequestBody SsoRequest r) {
        if (r == null) return new TokenDto(false, null);
        return service.exchangeSsoCode(r.slug(), r.code()).map(t -> new TokenDto(true, t)).orElse(new TokenDto(false, null));
    }
}
