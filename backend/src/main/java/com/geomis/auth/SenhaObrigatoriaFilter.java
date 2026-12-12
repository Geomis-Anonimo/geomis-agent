package com.geomis.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Senha inicial ou temporária (REGRAS.md 10.4): até trocar, a sessão só consegue ver quem é (/api/me),
 * trocar a senha e sair. Todo o resto responde 403 com code TROCAR_SENHA (o painel abre a troca).
 */
public class SenhaObrigatoriaFilter extends OncePerRequestFilter {
    private final ObjectProvider<SenhaService> senhas;

    public SenhaObrigatoriaFilter(ObjectProvider<SenhaService> senhas) {
        this.senhas = senhas;
    }

    static boolean liberado(String method, String path) {
        return ("GET".equals(method) && "/api/me".equals(path))
                || ("PUT".equals(method) && "/api/me/senha".equals(path))
                || ("POST".equals(method) && "/api/logout".equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String path = req.getRequestURI();
        if (auth instanceof JwtAuthenticationToken jwt && path.startsWith("/api/")
                && !liberado(req.getMethod(), path)
                && senhas.getObject().precisaTrocar(jwt.getToken().getSubject())) {
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"message\":\"Troque a sua senha para continuar.\",\"code\":\"TROCAR_SENHA\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
