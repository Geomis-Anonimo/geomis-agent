package com.geomis.noticias;

import com.geomis.noticias.FeedFetcher.Estado;
import com.geomis.noticias.FeedFetcher.Resposta;
import com.geomis.noticias.FeedFetcher.Transporte;
import com.geomis.tools.UrlGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Busca de feeds sem abrir socket: o transporte é simulado. SSRF, redirecionamento, tamanho, 403/429 e fonte fora do ar. */
class FeedFetcherTest {
    static final byte[] XML = "<rss><channel><item><title>x</title></item></channel></rss>".getBytes(StandardCharsets.UTF_8);

    /** Nomes públicos resolvem para 8.8.8.8; "interno.exemplo.com" resolve para 10.0.0.9 (como um DNS apontado para dentro). */
    static final UrlGuard.Resolver DNS = host -> {
        // IP literal (inclusive entre colchetes) não passa por DNS, como no InetAddress real
        if (host.matches("[\\[\\]0-9a-fA-F:.]+") && (host.contains(":") || host.matches("[0-9.]+"))) return new InetAddress[]{InetAddress.getByName(host)};
        return new InetAddress[]{InetAddress.getByName(host.startsWith("interno") ? "10.0.0.9" : "8.8.8.8")};
    };

    static Resposta ok(byte[] corpo) { return new Resposta(200, null, null, corpo.length, new ByteArrayInputStream(corpo)); }
    static Resposta redir(int status, String destino) { return new Resposta(status, destino, null, 0, new ByteArrayInputStream(new byte[0])); }
    static Resposta status(int s) { return new Resposta(s, null, null, 0, new ByteArrayInputStream(new byte[0])); }

    /** Transporte que responde por URL e anota o que foi pedido. */
    static class Falso implements Transporte {
        final List<String> pedidos = new ArrayList<>();
        final List<String> agentes = new ArrayList<>();
        final Function<URI, Resposta> resposta;
        Falso(Function<URI, Resposta> r) { this.resposta = r; }
        public Resposta get(URI uri, String ua, Duration t) {
            pedidos.add(uri.toString());
            agentes.add(ua);
            return resposta.apply(uri);
        }
    }

    static FeedFetcher com(Transporte t) { return new FeedFetcher(t, DNS, Duration.ofSeconds(5)); }

    @Test
    void baixaFeedEUsaUserAgentProprio() {
        Falso t = new Falso(u -> ok(XML));
        var r = com(t).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.OK, r.estado());
        assertArrayEquals(XML, r.corpo());
        assertEquals(List.of("GeomisNoticias/1.0"), t.agentes);
    }

    @Test
    void ipInternoNaUrlInicialNemChegaAoTransporte() {
        Falso t = new Falso(u -> ok(XML));
        for (String u : new String[]{"http://127.0.0.1/rss", "http://169.254.169.254/latest/meta-data/", "https://interno.exemplo.com/rss", "http://localhost/rss"}) {
            var r = com(t).buscar(u);
            assertEquals(Estado.ERRO, r.estado(), u);
        }
        assertTrue(t.pedidos.isEmpty(), "nenhuma requisição pode sair para endereço interno");
    }

    @Test
    void redirecionamentoParaIpInternoERecusado() {
        Falso t = new Falso(u -> switch (u.getHost()) {
            case "feed.exemplo.com" -> redir(302, "http://169.254.169.254/latest/meta-data/");
            default -> ok(XML);
        });
        var r = com(t).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
        assertTrue(r.mensagem().contains("Redirecionamento recusado"), r.mensagem());
        assertEquals(List.of("https://feed.exemplo.com/rss"), t.pedidos, "o destino interno não pode ser pedido");
    }

    @Test
    void redirecionamentoParaNomeQueResolveParaIpInternoERecusado() {
        Falso t = new Falso(u -> u.getHost().equals("feed.exemplo.com") ? redir(301, "https://interno.exemplo.com/x") : ok(XML));
        var r = com(t).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
        assertEquals(1, t.pedidos.size());
    }

    @Test
    void seguePedeRedirecionamentoPermanenteERelativo() {
        // GitHub Blog responde 301 (REGRAS.md 23.3)
        Falso t = new Falso(u -> switch (u.getPath()) {
            case "/feed/" -> redir(301, "https://github.blog/feed.xml");
            case "/feed.xml" -> redir(302, "/real.xml");
            default -> ok(XML);
        });
        var r = com(t).buscar("https://github.blog/feed/");
        assertEquals(Estado.OK, r.estado());
        assertEquals(List.of("https://github.blog/feed/", "https://github.blog/feed.xml", "https://github.blog/real.xml"), t.pedidos);
    }

    @Test
    void noMaximoCincoRedirecionamentos() {
        Falso t = new Falso(u -> redir(302, "https://feed.exemplo.com/" + (t0() + 1)));
        var r = com(t).buscar("https://feed.exemplo.com/0");
        assertEquals(Estado.ERRO, r.estado());
        assertTrue(r.mensagem().contains("Redirecionamentos demais"));
        assertEquals(6, t.pedidos.size(), "1 pedido inicial + 5 redirecionamentos");
    }

    private static int t0() { return 0; }

    @Test
    void feedGrandeAteTresMegaPassa_eMaiorQueIssoEhRecusado() {
        // Tecnoblog e PHP passam de 1 MB: precisa funcionar
        byte[] doisMb = new byte[2 * 1024 * 1024];
        assertEquals(Estado.OK, com(new Falso(u -> ok(doisMb))).buscar("https://feed.exemplo.com/rss").estado());
        byte[] quatroMb = new byte[4 * 1024 * 1024];
        // sem Content-Length confiável: o limite vale durante a leitura
        var semTamanho = new Falso(u -> new Resposta(200, null, null, -1, new ByteArrayInputStream(quatroMb)));
        var r = com(semTamanho).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
        assertTrue(r.mensagem().contains("3 MB"));
        // com Content-Length declarado: recusa sem ler
        var declarado = new Falso(u -> new Resposta(200, null, null, 50L * 1024 * 1024, new ByteArrayInputStream(new byte[10])));
        assertEquals(Estado.ERRO, com(declarado).buscar("https://feed.exemplo.com/rss").estado());
    }

    @Test
    void gzipPequenoQueExpandeDemaisEhRecusado() throws Exception {
        ByteArrayOutputStream bomba = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bomba)) { gz.write(new byte[20 * 1024 * 1024]); }
        assertTrue(bomba.size() < 100 * 1024);
        var t = new Falso(u -> new Resposta(200, null, "gzip", bomba.size(), new ByteArrayInputStream(bomba.toByteArray())));
        assertEquals(Estado.ERRO, com(t).buscar("https://feed.exemplo.com/rss").estado());
    }

    @Test
    void gzipNormalEhDescomprimido() throws Exception {
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(z)) { gz.write(XML); }
        var t = new Falso(u -> new Resposta(200, null, "gzip", z.size(), new ByteArrayInputStream(z.toByteArray())));
        assertArrayEquals(XML, com(t).buscar("https://feed.exemplo.com/rss").corpo());
    }

    @Test
    void erro403ViraBloqueadoENaoTentaDeNovo() {
        Falso t = new Falso(u -> status(403));
        var r = com(t).buscar("https://www.bleepingcomputer.com/feed/");
        assertEquals(Estado.BLOQUEADO, r.estado());
        assertNull(r.corpo());
        assertEquals(1, t.pedidos.size(), "403 não repete no mesmo ciclo");
    }

    @Test
    void erro429ViraLimitadoENaoTentaDeNovo() {
        Falso t = new Falso(u -> status(429));
        var r = com(t).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.LIMITADO, r.estado());
        assertEquals(1, t.pedidos.size());
    }

    @Test
    void outrosErrosHttpEFonteForaDoAr() {
        var r500 = com(new Falso(u -> status(503))).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r500.estado());
        assertTrue(r500.mensagem().contains("503"));
        Transporte caido = (u, ua, t) -> { throw new IOException("connection refused: detalhe interno que não deve vazar"); };
        var r = com(caido).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
        assertTrue(r.mensagem().startsWith("Fora do ar"));
        assertFalse(r.mensagem().contains("detalhe interno"));
    }

    @Test
    void semRespostaNoTempoLimite() {
        Transporte parado = (u, ua, t) -> { Thread.sleep(10_000); return ok(XML); };
        long ini = System.currentTimeMillis();
        var r = new FeedFetcher(parado, DNS, Duration.ofMillis(300)).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
        assertTrue(r.mensagem().startsWith("Fora do ar"));
        assertTrue(System.currentTimeMillis() - ini < 3000);
    }

    @Test
    void leituraLentaDoCorpoTambemEstouraOTempo() {
        InputStream gotejando = new InputStream() {
            public int read() throws IOException { return read(new byte[1], 0, 1); }
            public int read(byte[] b, int o, int l) throws IOException {
                try { Thread.sleep(50); } catch (InterruptedException e) { throw new IOException(e); }
                b[o] = 'a';
                return 1;
            }
        };
        var t = new Falso(u -> new Resposta(200, null, null, -1, gotejando));
        var r = new FeedFetcher(t, DNS, Duration.ofMillis(400)).buscar("https://feed.exemplo.com/rss");
        assertEquals(Estado.ERRO, r.estado());
    }

    @Test
    void umaFonteComErroNaoImpedeAsOutras() {
        Falso t = new Falso(u -> u.getHost().equals("ruim.exemplo.com") ? status(500) : ok(XML));
        FeedFetcher f = com(t);
        assertEquals(Estado.ERRO, f.buscar("https://ruim.exemplo.com/rss").estado());
        assertEquals(Estado.OK, f.buscar("https://boa.exemplo.com/rss").estado());
        assertEquals(Map.of(), Map.of());
    }
}
