package com.geomis.notify;

import java.net.URI;
import java.util.List;

/** Só aceitamos assinaturas apontando para serviços de push conhecidos (evita SSRF pelo "endpoint"). */
public final class PushHosts {
    private PushHosts() {}

    private static final List<String> SUFFIXES = List.of(
            "fcm.googleapis.com", "push.services.mozilla.com", "notify.windows.com",
            "push.apple.com", "android.googleapis.com");

    public static boolean allowed(String endpoint) {
        try {
            URI u = URI.create(endpoint);
            if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getRawUserInfo() != null) return false;
            if (u.getPort() != -1 && u.getPort() != 443) return false;
            String h = u.getHost().toLowerCase();
            return SUFFIXES.stream().anyMatch(s -> h.equals(s) || h.endsWith("." + s));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
