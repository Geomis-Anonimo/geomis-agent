package com.geomis.metricas;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;

/**
 * Conta as requisições da API (taxa, latência, 5xx e as que chegaram pelo proxy). Guarda só números: nada do conteúdo
 * da requisição. O filtro nunca interfere na resposta.
 */
@Component
public class RequestStats extends OncePerRequestFilter {
    private static final int MAX = 20_000;

    public record Janela(long total, long erros5xx, long viaProxy, double p95Ms) {}

    private final long[] duracoes = new long[MAX];
    private int n;
    private long total, erros5xx, viaProxy;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/") && !request.getRequestURI().startsWith("/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        long t0 = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            try {
                registrar((System.nanoTime() - t0) / 1_000_000, res.getStatus(), req.getHeader("X-Forwarded-For") != null || req.getHeader("X-Forwarded-Proto") != null);
            } catch (RuntimeException ignorado) {
                // métrica nunca derruba a requisição
            }
        }
    }

    synchronized void registrar(long ms, int status, boolean proxy) {
        total++;
        if (status >= 500) erros5xx++;
        if (proxy) viaProxy++;
        if (n < MAX) duracoes[n++] = ms;
    }

    /** Lê e zera os contadores desde a última leitura. */
    public synchronized Janela drenar() {
        double p95 = 0;
        if (n > 0) {
            long[] c = Arrays.copyOf(duracoes, n);
            Arrays.sort(c);
            p95 = c[Math.min(n - 1, (int) Math.ceil(n * 0.95) - 1)];
        }
        Janela j = new Janela(total, erros5xx, viaProxy, p95);
        total = erros5xx = viaProxy = 0;
        n = 0;
        return j;
    }
}
