package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * OAuth 2.0 (authorization code + PKCE, com refresh token) para servidores MCP. Ver REGRAS.md, seção 12.6.
 * Client ID, Client Secret e tokens ficam cifrados (AES-256-GCM, amarrados ao id do servidor).
 * O access token é renovado sozinho; se o refresh for recusado, o servidor vira "needs_auth" (botão Reconectar).
 */
@Service
public class McpOAuth {
    public static final String DEFAULT_AUTHORIZE_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    public static final String DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token";
    static final String CALLBACK_PATH = "/api/mcp-oauth/callback";
    static final String GOOGLE_SCOPE_PREFIX = "https://www.googleapis.com/auth/";
    private static final Pattern SCOPE = Pattern.compile("[A-Za-z0-9._:/\\-]{1,200}");
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration MARGIN = Duration.ofSeconds(60);
    private static final int MAX_BODY = 100_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Falha definitiva (refresh recusado, autorização negada): só o dono resolve, reconectando. */
    public static class ReauthException extends BusinessException {
        public ReauthException(String message) { super(message); }
    }

    record Tokens(String access, String refresh, long expiresAt) {}

    /** Linha do "state" já consumida (uso único). */
    record Pending(long serverId, String owner, String verifier, String redirectUri) {}

    private final JdbcTemplate jdbc;
    private final CredentialCipher cipher;
    private final UrlGuard.Resolver resolver;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public McpOAuth(JdbcTemplate jdbc, CredentialCipher cipher) {
        this(jdbc, cipher, UrlGuard.DNS, Clock.systemUTC());
    }

    McpOAuth(JdbcTemplate jdbc, CredentialCipher cipher, UrlGuard.Resolver resolver, Clock clock) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.resolver = resolver;
        this.clock = clock;
    }

    // ---------- validação do cadastro ----------

    /** Escopos separados por espaço, vírgula ou quebra de linha. No Google, "calendar.events" vira a URL completa. */
    static String normalizeScopes(String raw, String authorizeUrl) {
        if (raw == null || raw.isBlank()) return "";
        boolean google = authorizeUrl != null && URI.create(authorizeUrl).getHost() != null
                && URI.create(authorizeUrl).getHost().toLowerCase().endsWith("google.com");
        Set<String> out = new LinkedHashSet<>();
        for (String s : raw.trim().split("[\\s,]+")) {
            if (s.isEmpty()) continue;
            if (!SCOPE.matcher(s).matches()) throw new BusinessException("Escopo inválido: " + ToolPolicy.summarize(s, 40));
            out.add(google && !s.contains(":") && !s.contains("/") ? GOOGLE_SCOPE_PREFIX + s : s);
        }
        if (out.size() > 30) throw new BusinessException("Informe até 30 escopos.");
        return String.join(" ", out);
    }

    /** https obrigatório e sem apontar para dentro da rede (a URL do token é chamada pelo backend). */
    URI checkUrl(String url, String what) {
        try {
            return UrlGuard.check(url, resolver);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(what + ": " + e.getMessage());
        }
    }

    /** A URL de retorno é a do painel (/api/mcp-oauth/callback); http só em localhost (desenvolvimento). */
    static URI checkRedirect(String raw) {
        URI u;
        try {
            u = URI.create(raw == null ? "" : raw.trim());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("URL de retorno inválida.");
        }
        boolean https = "https".equalsIgnoreCase(u.getScheme());
        boolean local = "http".equalsIgnoreCase(u.getScheme())
                && ("localhost".equalsIgnoreCase(u.getHost()) || "127.0.0.1".equals(u.getHost()));
        if (!(https || local) || u.getRawUserInfo() != null || u.getRawQuery() != null || u.getRawFragment() != null
                || !CALLBACK_PATH.equals(u.getPath()) || raw.length() > 300) {
            throw new BusinessException("URL de retorno inválida.");
        }
        return u;
    }

    // ---------- 1º passo: mandar o dono para a tela de consentimento ----------

    /** Grava o state (uso único) e devolve a URL de autorização. Fluxo offline + consent para vir refresh token. */
    public String start(McpServer s, String redirectUri) {
        URI redirect = checkRedirect(redirectUri);
        if (!"oauth".equals(s.getAuthType())) throw new BusinessException("Este servidor não usa OAuth.");
        URI authorize = checkUrl(s.getOauthAuthorizeUrl(), "URL de autorização");
        String clientId = cipher.decrypt(s.getOauthClientIdEnc(), aad(s, "client_id"));

        jdbc.update("DELETE FROM mcp_oauth_state WHERE expires_at < now() OR server_id = ?", s.getId());
        String state = random(32);
        String verifier = random(48);
        jdbc.update("INSERT INTO mcp_oauth_state (state_hash, server_id, owner, verifier_enc, redirect_uri, expires_at) VALUES (?,?,?,?,?,?)",
                sha256(state), s.getId(), s.getOwner(), cipher.encrypt(verifier, aadState(state)), redirect.toString(),
                Timestamp.from(clock.instant().plus(STATE_TTL)));

        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", clientId);
        q.put("redirect_uri", redirect.toString());
        if (s.getOauthScopes() != null && !s.getOauthScopes().isBlank()) q.put("scope", s.getOauthScopes());
        q.put("state", state);
        q.put("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(sha256Bytes(verifier)));
        q.put("code_challenge_method", "S256");
        q.put("access_type", "offline"); // refresh token (Google)
        q.put("prompt", "consent");      // sem isso o Google só devolve refresh token na 1ª autorização
        String base = authorize.toString();
        return base + (base.contains("?") ? "&" : "?") + form(q);
    }

    /** Consome o state: vale uma vez só e por 10 minutos. Vazio = inválido, expirado ou já usado. */
    Optional<Pending> consumeState(String state) {
        if (state == null || state.length() < 20 || state.length() > 200) return Optional.empty();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "DELETE FROM mcp_oauth_state WHERE state_hash = ? AND expires_at > now() "
                        + "RETURNING server_id, owner, verifier_enc, redirect_uri", sha256(state));
        if (rows.isEmpty()) return Optional.empty();
        Map<String, Object> r = rows.get(0);
        return Optional.of(new Pending(((Number) r.get("server_id")).longValue(), (String) r.get("owner"),
                cipher.decrypt((String) r.get("verifier_enc"), aadState(state)), (String) r.get("redirect_uri")));
    }

    // ---------- 2º passo: trocar o código por tokens ----------

    /** Troca o código e grava os tokens. Sem refresh token a conexão duraria ~1h: recusa e pede para tentar de novo. */
    public void exchangeCode(McpServer s, String code, Pending p) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "authorization_code");
        f.put("code", code);
        f.put("redirect_uri", p.redirectUri());
        f.put("code_verifier", p.verifier());
        Tokens t = tokenRequest(s, f, null);
        if (t.refresh() == null) {
            throw new ReauthException("O servidor não devolveu refresh token. Reconecte e aceite o consentimento de novo "
                    + "(se persistir, remova o acesso do Geomis em myaccount.google.com/permissions).");
        }
        saveTokens(s, t);
    }

    // ---------- uso ----------

    /** Access token válido: renova antes de vencer. Serializa por servidor para duas chamadas não renovarem juntas. */
    public String accessToken(McpServer s) {
        synchronized (locks.computeIfAbsent(s.getId(), k -> new Object())) {
            Tokens t = loadTokens(s);
            if (t == null) throw new ReauthException("OAuth não autorizado. Use Autorizar/Reconectar na tela de MCPs.");
            if (t.expiresAt() - clock.instant().getEpochSecond() > MARGIN.toSeconds()) return t.access();
            if (t.refresh() == null) throw new ReauthException("Sem refresh token. Use Reconectar na tela de MCPs.");
            Map<String, String> f = new LinkedHashMap<>();
            f.put("grant_type", "refresh_token");
            f.put("refresh_token", t.refresh());
            Tokens n = tokenRequest(s, f, t.refresh()); // o servidor pode não mandar refresh novo: mantém o atual
            saveTokens(s, n);
            return n.access();
        }
    }

    // ---------- interno ----------

    private Tokens tokenRequest(McpServer s, Map<String, String> params, String keepRefresh) {
        URI token = checkUrl(s.getOauthTokenUrl(), "URL do token");
        Map<String, String> f = new LinkedHashMap<>(params);
        f.put("client_id", cipher.decrypt(s.getOauthClientIdEnc(), aad(s, "client_id")));
        f.put("client_secret", cipher.decrypt(s.getOauthClientSecretEnc(), aad(s, "client_secret")));
        HttpResponse<String> resp;
        try {
            resp = http.send(HttpRequest.newBuilder(token).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(form(f))).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Não consegui falar com o servidor de autorização.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Chamada interrompida.");
        }
        String body = resp.body() == null ? "" : resp.body();
        Map<String, Object> json;
        try {
            json = body.length() > MAX_BODY ? Map.of() : MiniJson.parseObject(body);
        } catch (RuntimeException e) {
            json = Map.of();
        }
        if (resp.statusCode() == 200 && json.get("access_token") instanceof String access && !access.isBlank()) {
            long ttl = json.get("expires_in") instanceof Number n ? n.longValue() : 3600;
            String refresh = json.get("refresh_token") instanceof String r && !r.isBlank() ? r : keepRefresh;
            return new Tokens(access, refresh, clock.instant().getEpochSecond() + Math.max(ttl, 60));
        }
        String err = json.get("error") instanceof String e ? ToolPolicy.summarize(e, 60) : "HTTP " + resp.statusCode();
        // 4xx = o servidor recusou (invalid_grant: revogado/expirado; invalid_client...): só reconectando.
        if (resp.statusCode() >= 400 && resp.statusCode() < 500) {
            throw new ReauthException("Autorização recusada pelo servidor (" + err + "). Use Reconectar.");
        }
        throw new BusinessException(HttpStatus.BAD_GATEWAY, "Servidor de autorização indisponível (" + err + ").");
    }

    private Tokens loadTokens(McpServer s) {
        List<String> r = jdbc.queryForList("SELECT oauth_tokens_enc FROM mcp_server WHERE id = ?", String.class, s.getId());
        if (r.isEmpty() || r.get(0) == null) return null;
        Map<String, Object> m = MiniJson.parseObject(cipher.decrypt(r.get(0), aad(s, "tokens")));
        return new Tokens((String) m.get("access"), m.get("refresh") instanceof String x ? x : null,
                m.get("expiresAt") instanceof Number n ? n.longValue() : 0);
    }

    private void saveTokens(McpServer s, Tokens t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("access", t.access());
        if (t.refresh() != null) m.put("refresh", t.refresh());
        m.put("expiresAt", t.expiresAt());
        jdbc.update("UPDATE mcp_server SET oauth_tokens_enc = ? WHERE id = ?",
                cipher.encrypt(MiniJson.stringify(m), aad(s, "tokens")), s.getId());
    }

    static String aad(McpServer s, String campo) {
        return "mcp_server:" + s.getId() + ":oauth_" + campo;
    }

    private static String aadState(String state) {
        return "mcp_oauth_state:" + sha256(state);
    }

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] sha256Bytes(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String s) {
        return HexFormat.of().formatHex(sha256Bytes(s));
    }

    private static String form(Map<String, String> m) {
        return String.join("&", m.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).toList());
    }
}
