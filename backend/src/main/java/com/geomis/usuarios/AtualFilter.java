package com.geomis.usuarios;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Depois do JWT: o usuário logado vira o {@link Atual} da requisição (o Hibernate filtra por ele).
 * Sem JWT (webhook, agente, sites) não define nada: cada um desses caminhos define o usuário certo.
 */
public class AtualFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwt)) {
            Atual.limpar(); // nunca herda o usuário de outra requisição da mesma thread
            chain.doFilter(req, res);
            return;
        }
        Atual.definir(jwt.getToken().getSubject());
        try {
            chain.doFilter(req, res);
        } finally {
            Atual.limpar();
        }
    }
}
