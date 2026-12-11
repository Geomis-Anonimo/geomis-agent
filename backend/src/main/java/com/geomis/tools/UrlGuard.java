package com.geomis.tools;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Proteção contra SSRF: um MCP cadastrado pela tela não pode apontar para dentro da VPS
 * (localhost, rede do Docker, metadados da nuvem). Checado no cadastro e antes de cada chamada.
 */
public final class UrlGuard {
    private UrlGuard() {}

    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    public static final Resolver DNS = InetAddress::getAllByName;

    /** Devolve a URI normalizada ou lança IllegalArgumentException com o motivo. */
    public static URI check(String raw, Resolver resolver) {
        if (raw == null || raw.isBlank() || raw.length() > 500) throw new IllegalArgumentException("Endereço inválido.");
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Endereço inválido.");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Só endereços https:// são aceitos.");
        }
        if (uri.getRawUserInfo() != null) throw new IllegalArgumentException("Endereço com usuário/senha não é aceito.");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("Endereço sem servidor.");
        String h = host.toLowerCase();
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")
                || !h.contains(".") && !h.contains(":")) {
            throw new IllegalArgumentException("Endereços locais ou da rede interna não são aceitos.");
        }

        InetAddress[] addrs;
        try {
            addrs = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Não consegui encontrar o servidor " + host + ".");
        }
        if (addrs.length == 0) throw new IllegalArgumentException("Não consegui encontrar o servidor " + host + ".");
        for (InetAddress a : addrs) {
            if (isPrivate(a)) {
                throw new IllegalArgumentException("Endereços locais ou da rede interna não são aceitos.");
            }
        }
        return uri;
    }

    static boolean isPrivate(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
            if (b0 == 0) return true;                               // 0.0.0.0/8
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;    // 100.64.0.0/10 (CGNAT)
            if (b0 == 192 && b1 == 0 && (b[2] & 0xff) == 0) return true; // 192.0.0.0/24
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;   // 198.18.0.0/15
            if (b0 >= 224) return true;                             // multicast e reservado
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) return true;                 // fc00::/7 (unique local)
            boolean v4mapped = true;
            for (int k = 0; k < 10; k++) if (b[k] != 0) { v4mapped = false; break; }
            if (v4mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return isPrivate(InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }
}
