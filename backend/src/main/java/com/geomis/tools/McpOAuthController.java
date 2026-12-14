package com.geomis.tools;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Retorno do OAuth dos MCPs. O navegador chega sem sessão (cookie SameSite=Strict não vai em volta de outro site),
 * então este caminho não pede JWT: só o X-Service-Token do painel e o state de uso único (REGRAS.md 12.6).
 */
@RestController
@RequestMapping("/auth/mcp-oauth")
public class McpOAuthController {

    public record CallbackRequest(@Size(max = 2048) String code, @Size(max = 200) String state, @Size(max = 100) String error) {}

    public record CallbackDto(String name) {}

    private final McpServerService servers;

    public McpOAuthController(McpServerService servers) {
        this.servers = servers;
    }

    @PostMapping("/callback")
    public CallbackDto callback(@Valid @RequestBody CallbackRequest r) {
        return new CallbackDto(servers.oauthCallback(r.code(), r.state(), r.error()));
    }
}
