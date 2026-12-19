package com.geomis.noticias;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Links dos itens: só http/https e forma normalizada (chave de duplicidade quando o item não tem guid). */
public final class LinkNormal {
    private LinkNormal() {}

    private static final Set<String> RASTREIO = Set.of("fbclid", "gclid", "mc_cid", "mc_eid", "ref", "ref_src", "igshid", "yclid");
    private static final Pattern PARAM_UTM = Pattern.compile("(?i)^utm_.*");

    /** Link seguro para abrir: http(s), sem usuário/senha, até 1000 caracteres. Null se não servir. */
    public static String seguro(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 1000 || s.chars().anyMatch(c -> c < 0x20 || c == 0x7f || c == ' ')) return null;
        try {
            URI u = URI.create(s);
            String esq = u.getScheme();
            if (esq == null || !(esq.equalsIgnoreCase("http") || esq.equalsIgnoreCase("https"))) return null;
            if (u.getHost() == null || u.getRawUserInfo() != null) return null;
            return s;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Minúsculo no servidor, sem fragmento, sem rastreio (utm_*), sem barra final. */
    public static String normalizar(String link) {
        String seguro = seguro(link);
        if (seguro == null) return link == null ? "" : link.trim();
        URI u = URI.create(seguro);
        StringBuilder sb = new StringBuilder(u.getScheme().toLowerCase(Locale.ROOT)).append("://").append(u.getHost().toLowerCase(Locale.ROOT));
        if (u.getPort() != -1 && u.getPort() != 80 && u.getPort() != 443) sb.append(':').append(u.getPort());
        String path = u.getRawPath() == null ? "" : u.getRawPath();
        while (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (!path.equals("/")) sb.append(path);
        if (u.getRawQuery() != null) {
            StringBuilder q = new StringBuilder();
            for (String p : u.getRawQuery().split("&")) {
                String nome = p.contains("=") ? p.substring(0, p.indexOf('=')) : p;
                if (p.isEmpty() || PARAM_UTM.matcher(nome).matches() || RASTREIO.contains(nome.toLowerCase(Locale.ROOT))) continue;
                if (q.length() > 0) q.append('&');
                q.append(p);
            }
            if (q.length() > 0) sb.append('?').append(q);
        }
        String out = sb.toString();
        return out.length() > 1000 ? out.substring(0, 1000) : out;
    }
}
