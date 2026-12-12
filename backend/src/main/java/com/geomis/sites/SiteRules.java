package com.geomis.sites;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Regras puras dos sites: nome (subdomínio), caminhos de arquivo e tipos permitidos. */
public final class SiteRules {
    private SiteRules() {}

    public static final int MAX_FILES = 200;
    public static final int MAX_FILE_CHARS = 512 * 1024;
    public static final int MAX_SITE_CHARS = 8 * 1024 * 1024;

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?$");
    private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._-]{0,79}$");

    /** Subdomínios que nunca podem virar site. */
    public static final Set<String> RESERVED = Set.of("www", "api", "app", "admin", "geomis", "geomis-agent", "painel",
            "mail", "smtp", "imap", "pop", "ftp", "ns1", "ns2", "evolution", "backend", "agent", "status", "static",
            "cdn", "assets", "auth", "login", "sso", "vpn", "git", "k8s", "kubernetes", "traefik", "grafana", "argocd",
            "hml", "homolog", "homologacao", "staging", "preview", "geomis-agent-hml");

    /** Tipos servidos. Nada executável no servidor: o site roda só no navegador. */
    public static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"), Map.entry("htm", "text/html; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"), Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"), Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"), Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("md", "text/markdown; charset=utf-8"), Map.entry("xml", "application/xml; charset=utf-8"),
            Map.entry("webmanifest", "application/manifest+json; charset=utf-8"), Map.entry("ico", "image/svg+xml"));

    public static String slug(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(s).matches()) {
            throw new IllegalArgumentException("Nome do site: 1 a 40 caracteres, letras minúsculas, números e hífen (não no início/fim).");
        }
        if (RESERVED.contains(s) || s.startsWith("xn--")) throw new IllegalArgumentException("O nome \"" + s + "\" é reservado.");
        return s;
    }

    /** Caminho de arquivo do site: relativo, sem "..", sem arquivo oculto, extensão permitida. */
    public static String filePath(String raw) {
        if (raw == null) throw new IllegalArgumentException("Caminho vazio.");
        String p = raw.replace('\\', '/').trim().replaceAll("^/+", "");
        if (p.isEmpty()) p = "index.html";
        if (p.endsWith("/")) p = p + "index.html";
        if (p.length() > 200) throw new IllegalArgumentException("Caminho longo demais.");
        String[] parts = p.split("/");
        if (parts.length > 6) throw new IllegalArgumentException("Pasta profunda demais.");
        for (String s : parts) {
            if (!SEGMENT.matcher(s).matches() || s.contains("..")) {
                throw new IllegalArgumentException("Nome inválido no caminho: \"" + s + "\".");
            }
        }
        if (contentType(p) == null) {
            throw new IllegalArgumentException("Tipo de arquivo não permitido. Use: " + String.join(", ", CONTENT_TYPES.keySet()) + ".");
        }
        return p;
    }

    public static String contentType(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot < path.lastIndexOf('/')) return null;
        return CONTENT_TYPES.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** URL pedida -> arquivo: "/" e "/sobre/" viram index.html; "/sobre" tenta "sobre" e depois "sobre/index.html". */
    public static java.util.List<String> candidates(String requestPath) {
        String p = requestPath == null ? "" : requestPath.replaceAll("^/+", "");
        if (p.isEmpty() || p.endsWith("/")) return java.util.List.of(p + "index.html");
        if (contentType(p) != null) return java.util.List.of(p);
        return java.util.List.of(p + ".html", p + "/index.html");
    }
}
