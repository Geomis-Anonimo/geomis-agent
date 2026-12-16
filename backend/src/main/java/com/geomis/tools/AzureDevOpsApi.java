package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Chamadas REST ao Azure DevOps (nuvem) com PAT. Sem Spring além do BusinessException.
 * O PAT só existe aqui, no cabeçalho Authorization: nunca vai para log, mensagem de erro ou modelo.
 * Respeita 429/Retry-After e traduz 401/403 dizendo qual escopo do PAT falta. Ver REGRAS.md, seção 12.8.
 */
public class AzureDevOpsApi {
    static final Pattern ORG_URL = Pattern.compile("^https://dev\\.azure\\.com/([A-Za-z0-9][A-Za-z0-9._-]{0,49})/?$");
    static final int MAX_BODY_CHARS = 2_000_000;
    static final int MAX_ATTEMPTS = 3;
    static final long MAX_WAIT_MS = 20_000;

    /** Resposta crua de uma chamada HTTP. */
    public record Resp(int status, String body, Map<String, String> headers) {
        String header(String n) { return headers == null ? null : headers.get(n.toLowerCase()); }
    }

    /** Camada HTTP (trocada por uma simulação nos testes). */
    public interface Transport {
        Resp send(String method, URI uri, Map<String, String> headers, String body) throws IOException;
    }

    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    /** Uma regra violada num work item (campo + motivo), lida do corpo do 400. */
    public record RuleError(String reference, String name, String flags, String message) {}

    /** 400 de validação de regras do work item (TF401320 e similares), com todos os campos que a API informou. */
    public static class ValidationFailure extends BusinessException {
        private final List<RuleError> errors;
        private final String apiMessage;

        ValidationFailure(String apiMessage, List<RuleError> errors) {
            super(HttpStatus.BAD_REQUEST, "O Azure DevOps recusou os dados: " + apiMessage);
            this.errors = errors;
            this.apiMessage = apiMessage;
        }

        public List<RuleError> errors() { return errors; }
        public String apiMessage() { return apiMessage; }
    }

    private static final Pattern RULE_TEXT = Pattern.compile("TF\\d+: Rule Error for field ([^\\n]+?)\\. Error code: ([^\\n.]+(?:, [^\\n.]+)*)");

    /** Transporte real: sem seguir redirecionamento, resposta limitada. */
    public static final Transport HTTP = new Transport() {
        private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();

        @Override
        public Resp send(String method, URI uri, Map<String, String> headers, String body) throws IOException {
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(40));
            headers.forEach(b::header);
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            try {
                HttpResponse<java.io.InputStream> r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
                try (java.io.InputStream in = r.body()) {
                    byte[] bytes = in.readNBytes(MAX_BODY_CHARS + 1);
                    if (bytes.length > MAX_BODY_CHARS) throw new IOException("Resposta do Azure DevOps grande demais.");
                    Map<String, String> h = new java.util.HashMap<>();
                    r.headers().map().forEach((k, v) -> { if (!v.isEmpty()) h.put(k.toLowerCase(), v.get(0)); });
                    return new Resp(r.statusCode(), new String(bytes, StandardCharsets.UTF_8), h);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Chamada interrompida.");
            }
        }
    };

    private final String org;      // https://dev.azure.com/<org>, sem barra final
    private final String pat;
    private final String authorization;
    private final Transport transport;
    private final Sleeper sleeper;

    public AzureDevOpsApi(String orgUrl, String pat, Transport transport, Sleeper sleeper) {
        this.org = normalizeOrg(orgUrl);
        this.pat = pat;
        this.authorization = "Basic " + Base64.getEncoder().encodeToString((":" + pat).getBytes(StandardCharsets.UTF_8));
        this.transport = transport;
        this.sleeper = sleeper;
    }

    /** Só a nuvem (dev.azure.com/<org>): evita apontar o PAT para outro servidor. */
    public static String normalizeOrg(String raw) {
        var m = ORG_URL.matcher(raw == null ? "" : raw.trim());
        if (!m.matches()) {
            throw new BusinessException("Informe a organização no formato https://dev.azure.com/<organização>.");
        }
        return "https://dev.azure.com/" + m.group(1);
    }

    public static String validPat(String pat) {
        String p = pat == null ? "" : pat.trim();
        if (p.isEmpty() || p.length() > 200 || p.chars().anyMatch(c -> c <= 32 || c == 127)) {
            throw new BusinessException("Informe o PAT do Azure DevOps (sem espaços).");
        }
        return p;
    }

    public String org() { return org; }

    /** Escopo do cache de metadados: organização + impressão digital do PAT (donos diferentes nunca compartilham). */
    String cacheScope() {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest((org + "|" + pat).getBytes(StandardCharsets.UTF_8));
            return org + "#" + java.util.HexFormat.of().formatHex(h, 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Segmento de caminho codificado (espaço = %20). */
    public static String seg(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public static String q(String s) { return seg(s); }

    public Map<String, Object> get(String area, String path) throws IOException {
        return call("GET", area, path, null, null);
    }

    public Map<String, Object> send(String method, String area, String path, String contentType, String body) throws IOException {
        return call(method, area, path, contentType, body);
    }

    /**
     * @param area o que a chamada exige do PAT (texto para o aviso de 401/403), ex.: "Build (Read)"
     * @param path caminho a partir da organização, com a query (ex.: "/proj/_apis/build/builds?$top=1&api-version=7.1")
     */
    Map<String, Object> call(String method, String area, String path, String contentType, String body) throws IOException {
        URI uri = URI.create(org + path);
        Map<String, String> h = new java.util.LinkedHashMap<>();
        h.put("Authorization", authorization);
        h.put("Accept", "application/json");
        if (body != null) h.put("Content-Type", contentType == null ? "application/json" : contentType);
        Resp r = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            r = transport.send(method, uri, h, body);
            if (r.status() != 429) break;
            long wait = retryAfterMillis(r);
            if (attempt == MAX_ATTEMPTS || wait > MAX_WAIT_MS) {
                throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS,
                        "O Azure DevOps limitou as requisições. Tente de novo em " + Math.max(1, wait / 1000) + " s.");
            }
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Chamada interrompida.");
            }
        }
        return parse(r, area);
    }

    private static long retryAfterMillis(Resp r) {
        String v = r.header("retry-after");
        if (v == null) v = r.header("x-ratelimit-delay");
        try {
            return Math.max(1, Math.min(Long.parseLong(v.trim()), 3600)) * 1000L;
        } catch (RuntimeException e) {
            return 2000;
        }
    }

    private Map<String, Object> parse(Resp r, String area) {
        int s = r.status();
        String ct = r.header("content-type");
        boolean html = ct != null && ct.toLowerCase().contains("text/html");
        // PAT inválido/expirado: o Azure DevOps costuma responder 203 com a página de login em HTML
        if (s == 401 || s == 203 || (s == 200 && html)) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "O Azure DevOps recusou o PAT (inválido, expirado ou de outra organização). "
                    + "Crie um novo PAT e troque a credencial na tela de MCPs. Escopo necessário para esta ação: " + area + ".");
        }
        if (s == 403) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "O PAT não tem permissão para esta ação. Escopo que falta: " + area
                    + ". Edite o PAT no Azure DevOps (ou crie outro) e troque a credencial na tela de MCPs. " + detail(r));
        }
        if (s == 404) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado no Azure DevOps (projeto, repositório ou item inexistente, ou sem acesso). " + detail(r));
        if (s == 400) {
            ValidationFailure v = validation(r);
            if (v != null) throw v;
        }
        if (s < 200 || s >= 300) throw new BusinessException(HttpStatus.BAD_GATEWAY, "Azure DevOps respondeu " + s + ". " + detail(r));
        String b = r.body();
        if (b == null || b.isBlank()) return Map.of();
        try {
            Object o = MiniJson.parse(b);
            if (o instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked") Map<String, Object> mm = (Map<String, Object>) m;
                return mm;
            }
        } catch (IllegalArgumentException ignored) {
            // cai no erro abaixo
        }
        throw new BusinessException(HttpStatus.BAD_GATEWAY, "Resposta inesperada do Azure DevOps.");
    }

    /** Lê as regras violadas do 400 (customProperties.RuleValidationErrors e/ou o texto TF401320); null se não for validação. */
    private ValidationFailure validation(Resp r) {
        Map<String, Object> o;
        try {
            o = MiniJson.parseObject(r.body());
        } catch (RuntimeException e) {
            return null;
        }
        String msg = scrub(String.valueOf(o.getOrDefault("message", "")));
        List<RuleError> errors = new java.util.ArrayList<>();
        Object cp = o.get("customProperties");
        if (cp instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!"rulevalidationerrors".equalsIgnoreCase(String.valueOf(e.getKey())) || !(e.getValue() instanceof List<?> l)) continue;
                for (Object x : l) {
                    if (!(x instanceof Map<?, ?> f)) continue;
                    String ref = text(f, "fieldReferenceName", "referenceName");
                    String name = text(f, "fieldName", "name");
                    String flags = text(f, "fieldStatusFlags", "statusFlags");
                    String em = text(f, "errorMessage", "message");
                    if (!ref.isEmpty() || !name.isEmpty() || !em.isEmpty()) errors.add(new RuleError(ref, name, flags, scrub(em)));
                }
            }
        }
        var m = RULE_TEXT.matcher(msg);
        if (errors.isEmpty() && m.find()) errors.add(new RuleError("", m.group(1).trim(), m.group(2).trim(), ""));
        if (errors.isEmpty() && !msg.contains("TF4013")) return null;
        return new ValidationFailure(ToolPolicy.summarize(msg, 400), errors);
    }

    private static String text(Map<?, ?> m, String... keys) {
        for (String k : keys) if (m.get(k) != null) return String.valueOf(m.get(k));
        return "";
    }

    private String detail(Resp r) {
        try {
            Object m = MiniJson.parseObject(r.body()).get("message");
            if (m != null) return scrub(ToolPolicy.summarize(String.valueOf(m), 300));
        } catch (RuntimeException ignored) {
            // corpo não é JSON
        }
        return "";
    }

    /** Defesa extra: o PAT nunca aparece em mensagem. */
    String scrub(String text) {
        return pat == null || pat.isEmpty() || text == null ? text : text.replace(pat, "***");
    }

    static List<?> list(Object o) { return o instanceof List<?> l ? l : List.of(); }
}
