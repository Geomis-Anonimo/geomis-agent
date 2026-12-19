package com.geomis.noticias;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** XML de feed é não confiável: XXE, bomba de entidades, HTML no resumo, links perigosos. */
class FeedParserTest {
    static final Instant AGORA = Instant.parse("2026-12-19T12:00:00Z");

    static List<FeedParser.Item> ler(String xml) throws Exception {
        return FeedParser.ler(xml.getBytes(StandardCharsets.UTF_8), AGORA);
    }

    @Test
    void rss2() throws Exception {
        var itens = ler("""
                <?xml version="1.0"?><rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/"><channel><title>Blog</title>
                <item><title>Java 25 chega</title><link>https://exemplo.com/java-25?utm_source=x</link><guid isPermaLink="false">abc-123</guid>
                  <description><![CDATA[<p>Resumo com <b>negrito</b> &amp; mais.</p>]]></description><pubDate>Fri, 18 Dec 2026 10:30:00 GMT</pubDate></item>
                <item><title>Sem guid</title><link>https://Exemplo.com/post/?utm_campaign=y#topo</link><description>texto</description></item>
                </channel></rss>""");
        assertEquals(2, itens.size());
        assertEquals("abc-123", itens.get(0).chave());
        assertEquals("Resumo com negrito & mais.", itens.get(0).resumo());
        assertEquals(Instant.parse("2026-12-18T10:30:00Z"), itens.get(0).publicadaEm());
        assertEquals("https://exemplo.com/post", itens.get(1).chave(), "sem guid: link normalizado");
        assertEquals(AGORA, itens.get(1).publicadaEm(), "sem data: agora");
    }

    @Test
    void atom() throws Exception {
        var itens = ler("""
                <feed xmlns="http://www.w3.org/2005/Atom"><title>Go</title>
                <entry><title>Go 1.26</title><id>tag:go.dev,2026:go1.26</id>
                  <link rel="self" href="https://go.dev/self"/><link rel="alternate" href="https://go.dev/blog/go1.26"/>
                  <published>2026-12-17T09:00:00-03:00</published><summary>Release notes</summary></entry>
                </feed>""");
        assertEquals(1, itens.size());
        assertEquals("tag:go.dev,2026:go1.26", itens.get(0).chave());
        assertEquals("https://go.dev/blog/go1.26", itens.get(0).link());
        assertEquals(Instant.parse("2026-12-17T12:00:00Z"), itens.get(0).publicadaEm());
    }

    @Test
    void rdf() throws Exception {
        var itens = ler("""
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <channel><title>x</title></channel>
                <item><title>Item RDF</title><link>https://exemplo.com/r</link><dc:date>2026-12-10T00:00:00Z</dc:date></item></rdf:RDF>""");
        assertEquals(1, itens.size());
        assertEquals(Instant.parse("2026-12-10T00:00:00Z"), itens.get(0).publicadaEm());
    }

    @Test
    void xxeComEntidadeExternaERecusado() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<rss><channel><item><title>&xxe;</title><link>https://exemplo.com/a</link></item></channel></rss>";
        var e = assertThrows(FeedParser.FeedInvalido.class, () -> ler(xxe));
        assertFalse(e.getMessage().contains("root:"));
    }

    @Test
    void xxeComEntidadeDeRedeERecusado() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY xxe SYSTEM \"http://169.254.169.254/latest/meta-data/\">]>"
                + "<rss><channel><item><title>&xxe;</title><link>https://exemplo.com/a</link></item></channel></rss>";
        assertThrows(FeedParser.FeedInvalido.class, () -> ler(xxe));
    }

    @Test
    void bombaDeEntidadesERecusada() {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\"?><!DOCTYPE lolz [<!ENTITY lol \"lol\">");
        for (int i = 1; i <= 9; i++) {
            sb.append("<!ENTITY lol").append(i).append(" \"");
            for (int k = 0; k < 10; k++) sb.append("&").append(i == 1 ? "lol" : "lol" + (i - 1)).append(";");
            sb.append("\">");
        }
        sb.append("]><rss><channel><item><title>&lol9;</title><link>https://exemplo.com/a</link></item></channel></rss>");
        long ini = System.currentTimeMillis();
        assertThrows(FeedParser.FeedInvalido.class, () -> ler(sb.toString()));
        assertTrue(System.currentTimeMillis() - ini < 2000);
    }

    @Test
    void naoEFeedERecusado() {
        assertThrows(FeedParser.FeedInvalido.class, () -> ler("<html><body>oi</body></html>"));
        assertThrows(FeedParser.FeedInvalido.class, () -> ler("isto nem é xml"));
        assertThrows(FeedParser.FeedInvalido.class, () -> ler(""));
    }

    @Test
    void htmlDoResumoNuncaSobra() throws Exception {
        var itens = ler("""
                <rss><channel><item><title>&lt;b&gt;Título&lt;/b&gt; &lt;script&gt;alert(1)&lt;/script&gt;</title><link>https://exemplo.com/a</link>
                <description>&lt;p onclick="x()"&gt;Olá &lt;img src=x onerror=alert(1)&gt; mundo&lt;/p&gt;&lt;script&gt;roubar()&lt;/script&gt;&lt;style&gt;p{}&lt;/style&gt;fim</description></item></channel></rss>""");
        assertEquals("Título", itens.get(0).titulo());
        assertEquals("Olá mundo fim", itens.get(0).resumo());
        for (String s : new String[]{itens.get(0).titulo(), itens.get(0).resumo()}) {
            assertFalse(s.contains("<") || s.contains("script") || s.contains("onerror"), s);
        }
    }

    @Test
    void resumoTemNoMaximoTrezentosCaracteres() throws Exception {
        String longo = "palavra ".repeat(200);
        var itens = ler("<rss><channel><item><title>t</title><link>https://exemplo.com/a</link><description>" + longo + "</description></item></channel></rss>");
        String r = itens.get(0).resumo();
        assertTrue(r.length() <= 300, "tamanho " + r.length());
        assertTrue(r.endsWith("…"));
    }

    @Test
    void linksPerigososSaoDescartados() throws Exception {
        var itens = ler("""
                <rss><channel>
                <item><title>JS</title><link>javascript:alert(1)</link></item>
                <item><title>Data</title><link>data:text/html,&lt;script&gt;1&lt;/script&gt;</link></item>
                <item><title>Arquivo</title><link>file:///etc/passwd</link></item>
                <item><title>Credencial</title><link>https://user:senha@exemplo.com/a</link></item>
                <item><title>Bom</title><link>https://exemplo.com/ok</link></item>
                </channel></rss>""");
        assertEquals(1, itens.size());
        assertEquals("https://exemplo.com/ok", itens.get(0).link());
    }

    @Test
    void dataNoFuturoViraAgora() throws Exception {
        var itens = ler("<rss><channel><item><title>t</title><link>https://exemplo.com/a</link><pubDate>Mon, 01 Jan 2035 00:00:00 GMT</pubDate></item></channel></rss>");
        assertEquals(AGORA, itens.get(0).publicadaEm());
    }

    @Test
    void feedGrandeComMuitosItensFicaLimitado() throws Exception {
        StringBuilder sb = new StringBuilder("<rss><channel>");
        for (int i = 0; i < 2000; i++) {
            sb.append("<item><title>Notícia ").append(i).append("</title><link>https://exemplo.com/").append(i).append("</link><description>")
              .append("texto ".repeat(100)).append("</description></item>");
        }
        sb.append("</channel></rss>");
        assertTrue(sb.length() > 1024 * 1024, "mais de 1 MB, como Tecnoblog e PHP");
        assertEquals(FeedParser.MAX_ITENS, ler(sb.toString()).size());
    }

    @Test
    void textoLimpoEntidades() {
        assertEquals("a & b < c > d \"e\" 'f' …", TextoLimpo.limpar("a &amp; b &lt; c &gt; d &quot;e&quot; &#39;f&#39; &#x2026;"));
        assertEquals("", TextoLimpo.limpar(null));
        assertEquals("sem", TextoLimpo.limpar("sem <b fim"), "tag aberta e sem fim some inteira");
    }
}
