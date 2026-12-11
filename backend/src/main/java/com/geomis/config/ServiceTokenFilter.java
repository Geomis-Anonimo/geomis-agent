package com.geomis.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Primeira camada: toda chamada ao backend precisa do X-Service-Token do BFF.
 * Assim, nem um container da mesma rede consegue usar a API sem o segredo.
 * Exceções: o webhook da Evolution (segredo próprio) e /internal/** (token do agente).
 * A segunda camada (JWT do usuário) vem depois, no Spring Security.
 */
public class ServiceTokenFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Service-Token";

    private final byte[] token;

    public ServiceTokenFilter(String token) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // webhook usa o próprio segredo; /internal/** usa o X-Agent-Token (AgentTokenFilter)
        return uri.startsWith("/webhook/evolution/") || uri.startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader(HEADER);
        if (given == null || !MessageDigest.isEqual(token, given.getBytes(StandardCharsets.UTF_8))) {
            res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        chain.doFilter(req, res);
    }
}
