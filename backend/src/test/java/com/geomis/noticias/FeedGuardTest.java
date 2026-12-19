package com.geomis.noticias;

import com.geomis.tools.UrlGuard;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.junit.jupiter.api.Assertions.*;

/** SSRF: a checagem vale depois do DNS (REGRAS.md 23.3). */
class FeedGuardTest {
    static InetAddress ip(String s) {
        try { return InetAddress.getByName(s); } catch (UnknownHostException e) { throw new IllegalStateException(e); }
    }

    static UrlGuard.Resolver dns(String... enderecos) {
        return host -> {
            InetAddress[] out = new InetAddress[enderecos.length];
            for (int i = 0; i < enderecos.length; i++) out[i] = ip(enderecos[i]);
            return out;
        };
    }

    @Test
    void enderecosInternosSaoRecusados() {
        for (String s : new String[]{"127.0.0.1", "127.1.2.3", "10.0.0.5", "172.16.0.1", "172.31.255.1", "192.168.1.1", "169.254.169.254",
                "0.0.0.0", "100.64.0.1", "::1", "fe80::1", "fd00:ec2::254", "::ffff:127.0.0.1", "::ffff:10.1.1.1", "224.0.0.1"}) {
            assertTrue(FeedGuard.interno(ip(s)), s);
        }
        for (String s : new String[]{"8.8.8.8", "151.101.1.1", "2606:4700:4700::1111"}) assertFalse(FeedGuard.interno(ip(s)), s);
    }

    @Test
    void ipLiteralInternoNaUrl() {
        for (String u : new String[]{"http://127.0.0.1/feed", "http://10.0.0.1/x", "http://169.254.169.254/latest/meta-data/",
                "http://[::1]/feed", "https://192.168.0.10/rss", "http://[fd00:ec2::254]/"}) {
            assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar(u, UrlGuard.DNS), u);
        }
    }

    @Test
    void nomesLocaisSemNemConsultarODns() {
        UrlGuard.Resolver naoDeveChamar = h -> { throw new AssertionError("não devia resolver " + h); };
        for (String u : new String[]{"http://localhost/feed", "http://app.localhost/x", "http://servidor/feed", "http://db.internal/x", "http://impressora.local/rss"}) {
            assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar(u, naoDeveChamar), u);
        }
    }

    @Test
    void nomePublicoQueResolveParaIpInternoERecusado() {
        // DNS apontando para dentro da VPS (ou rebinding): a checagem é no IP, não no nome
        assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar("https://feed.exemplo.com/rss", dns("10.1.2.3")));
        // basta UM endereço interno entre os devolvidos
        assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar("https://feed.exemplo.com/rss", dns("8.8.8.8", "127.0.0.1")));
    }

    @Test
    void soHttpEHttpsSemUsuarioESenhaEPortasComuns() {
        UrlGuard.Resolver ok = dns("8.8.8.8");
        assertEquals("http://feed.exemplo.com/rss", FeedGuard.verificar("http://feed.exemplo.com/rss", ok).toString());
        assertEquals("https://feed.exemplo.com:443/rss", FeedGuard.verificar("https://feed.exemplo.com:443/rss", ok).toString());
        for (String u : new String[]{"file:///etc/passwd", "ftp://feed.exemplo.com/rss", "gopher://feed.exemplo.com/", "javascript:alert(1)",
                "https://user:senha@feed.exemplo.com/rss", "http://feed.exemplo.com:8080/rss", "http://feed.exemplo.com:22/", "", "não é url"}) {
            assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar(u, ok), u);
        }
    }

    @Test
    void servidorInexistente() {
        UrlGuard.Resolver nada = h -> { throw new UnknownHostException(h); };
        var e = assertThrows(IllegalArgumentException.class, () -> FeedGuard.verificar("https://nao-existe.exemplo.com/rss", nada));
        assertTrue(e.getMessage().contains("encontrar"));
    }
}
