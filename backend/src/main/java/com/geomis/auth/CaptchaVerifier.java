package com.geomis.auth;

import com.geomis.tools.MiniJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Captcha do login: Cloudflare Turnstile (REGRAS.md 10.4). O navegador resolve o desafio e manda um token;
 * o backend confere o token com a Cloudflare usando a chave secreta (TURNSTILE_SECRET_KEY), que nunca sai daqui.
 *
 * Sem a chave secreta, o captcha fica desligado (instalação nova, testes): o login segue com senha + código.
 * Com a chave, falha fechado: se a Cloudflare não responder, o login é recusado.
 */
@Component
public class CaptchaVerifier {
    private static final Logger log = LoggerFactory.getLogger(CaptchaVerifier.class);
    static final URI SITEVERIFY = URI.create("https://challenges.cloudflare.com/turnstile/v0/siteverify");
    /** Ação marcada no widget da tela de login: token de outro widget não serve aqui. */
    static final String ACAO = "login";
    static final int MAX_TOKEN = 2048;

    private final String secret;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public CaptchaVerifier(@Value("${geomis.turnstile-secret:}") String secret) {
        this.secret = secret == null ? "" : secret.strip();
        if (this.secret.isEmpty()) log.warn("Captcha do login desligado: defina TURNSTILE_SECRET_KEY (e TURNSTILE_SITE_KEY no web)");
    }

    public boolean ligado() {
        return !secret.isEmpty();
    }

    /** true se o token é válido (ou se o captcha está desligado). Token é de uso único. */
    public boolean confere(String token, String ip) {
        if (!ligado()) return true;
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN) return false;
        try {
            String form = "secret=" + enc(secret) + "&response=" + enc(token) + (ip != null ? "&remoteip=" + enc(ip) : "");
            HttpRequest req = HttpRequest.newBuilder(SITEVERIFY)
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200 || res.body() == null || res.body().length() > 20_000) {
                log.warn("Captcha: Cloudflare respondeu {}", res.statusCode());
                return false;
            }
            return valido(MiniJson.parseObject(res.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("Captcha: não foi possível conferir ({})", e.getClass().getSimpleName());
            return false; // falha fechado
        }
    }

    /** Resposta da Cloudflare: success = true e a ação do widget é a do login. */
    static boolean valido(Map<String, Object> r) {
        if (r == null || !Boolean.TRUE.equals(r.get("success"))) return false;
        Object acao = r.get("action");
        return acao == null || ACAO.equals(acao);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
