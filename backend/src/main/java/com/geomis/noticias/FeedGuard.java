package com.geomis.noticias;

import com.geomis.tools.UrlGuard;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Proteção contra SSRF da busca de feeds (REGRAS.md 23.3). Aceita só http e https e recusa tudo que aponte para dentro
 * da VPS: localhost, faixas privadas, link-local, metadados de nuvem. O IP é conferido DEPOIS de resolver o DNS
 * (todos os endereços devolvidos) e de novo a cada redirecionamento.
 */
public final class FeedGuard {
    private FeedGuard() {}

    /** Devolve a URI ou lança IllegalArgumentException com o motivo (texto já em português para a tela). */
    public static URI verificar(String raw, UrlGuard.Resolver resolver) {
        if (raw == null || raw.isBlank() || raw.length() > 500) throw new IllegalArgumentException("Endereço inválido.");
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Endereço inválido.");
        }
        String esquema = uri.getScheme();
        if (esquema == null || !(esquema.equalsIgnoreCase("http") || esquema.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("Só endereços http:// ou https:// são aceitos.");
        }
        if (uri.getRawUserInfo() != null) throw new IllegalArgumentException("Endereço com usuário/senha não é aceito.");
        int porta = uri.getPort();
        if (porta != -1 && porta != 80 && porta != 443) throw new IllegalArgumentException("Só as portas 80 e 443 são aceitas.");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("Endereço sem servidor.");
        String h = host.toLowerCase();
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")
                || (!h.contains(".") && !h.contains(":"))) {
            throw new IllegalArgumentException("Endereços locais ou da rede interna não são aceitos.");
        }
        InetAddress[] enderecos;
        try {
            enderecos = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Não consegui encontrar o servidor " + host + ".");
        }
        if (enderecos == null || enderecos.length == 0) throw new IllegalArgumentException("Não consegui encontrar o servidor " + host + ".");
        for (InetAddress a : enderecos) {
            if (interno(a)) throw new IllegalArgumentException("Endereços locais ou da rede interna não são aceitos.");
        }
        return uri;
    }

    /** Loopback, qualquer-local, link-local (inclui 169.254.169.254 e fe80::), privados, CGNAT, multicast e reservados. */
    static boolean interno(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
            if (b0 == 0) return true;                                      // 0.0.0.0/8
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;          // 100.64.0.0/10 (CGNAT)
            if (b0 == 192 && b1 == 0 && (b[2] & 0xff) == 0) return true;  // 192.0.0.0/24
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;         // 198.18.0.0/15
            if (b0 >= 240) return true;                                    // reservado
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) return true;                        // fc00::/7 (inclui fd00:ec2::254, metadados AWS)
            boolean zeros = true;
            for (int k = 0; k < 10; k++) if (b[k] != 0) { zeros = false; break; }
            if (zeros && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) { // ::ffff:a.b.c.d
                try {
                    return interno(InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }
}
