package com.geomis.noticias;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lê RSS 2.0, RSS 1.0 (RDF) e Atom. O XML do feed é não confiável (REGRAS.md 23.3): DOCTYPE recusado (nada de
 * entidades externas nem bomba de entidades), sem XInclude, sem acesso a rede ou arquivo. O texto sai limpo, sem HTML.
 */
public final class FeedParser {
    private FeedParser() {}

    public static final int MAX_ITENS = 100;

    /** Um item já limpo. {@code chave} = guid ou link normalizado. */
    public record Item(String chave, String titulo, String resumo, String link, Instant publicadaEm) {}

    public static class FeedInvalido extends Exception {
        public FeedInvalido(String m) { super(m); }
    }

    static DocumentBuilder construtor() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setNamespaceAware(true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        DocumentBuilder b = f.newDocumentBuilder();
        b.setEntityResolver((publicId, systemId) -> { throw new org.xml.sax.SAXException("Entidade externa recusada."); });
        return b;
    }

    public static List<Item> ler(byte[] xml, Instant agora) throws FeedInvalido {
        Document doc;
        try {
            doc = construtor().parse(new InputSource(new ByteArrayInputStream(xml)));
        } catch (org.xml.sax.SAXException e) {
            throw new FeedInvalido("XML inválido ou com recursos não permitidos (DOCTYPE/entidades).");
        } catch (Exception e) {
            throw new FeedInvalido("Não consegui ler o XML do feed.");
        }
        Element raiz = doc.getDocumentElement();
        if (raiz == null) throw new FeedInvalido("Feed vazio.");
        String nome = local(raiz);
        List<Element> itens = new ArrayList<>();
        boolean atom;
        if (nome.equals("feed")) {
            atom = true;
            filhos(raiz, "entry", itens);
        } else if (nome.equals("rss") || nome.equals("RDF")) {
            atom = false;
            coletar(raiz, "item", itens);
        } else {
            throw new FeedInvalido("Isto não parece um feed RSS ou Atom.");
        }
        List<Item> out = new ArrayList<>();
        for (Element e : itens) {
            Item it = atom ? atom(e, agora) : rss(e, agora);
            if (it != null) out.add(it);
            if (out.size() >= MAX_ITENS) break;
        }
        return out;
    }

    private static Item rss(Element e, Instant agora) {
        String titulo = TextoLimpo.titulo(texto(e, "title"));
        String link = LinkNormal.seguro(texto(e, "link"));
        String guid = texto(e, "guid");
        if (link == null && guid != null && LinkNormal.seguro(guid) != null) link = LinkNormal.seguro(guid); // guid isPermaLink
        String resumo = TextoLimpo.resumo(primeiro(texto(e, "description"), texto(e, "summary"), texto(e, "encoded")));
        Instant data = data(primeiro(texto(e, "pubDate"), texto(e, "date"), texto(e, "published")), agora);
        return montar(guid, titulo, resumo, link, data);
    }

    private static Item atom(Element e, Instant agora) {
        String titulo = TextoLimpo.titulo(texto(e, "title"));
        String link = null;
        String qualquer = null;
        NodeList ls = e.getChildNodes();
        for (int i = 0; i < ls.getLength(); i++) {
            if (ls.item(i) instanceof Element l && local(l).equals("link")) {
                String rel = l.getAttribute("rel");
                String href = LinkNormal.seguro(l.getAttribute("href"));
                if (href == null) continue;
                if (rel.isEmpty() || rel.equals("alternate")) { link = href; break; }
                if (qualquer == null && !rel.equals("self") && !rel.equals("enclosure")) qualquer = href;
            }
        }
        if (link == null) link = qualquer;
        String resumo = TextoLimpo.resumo(primeiro(texto(e, "summary"), texto(e, "content")));
        Instant data = data(primeiro(texto(e, "published"), texto(e, "updated")), agora);
        return montar(texto(e, "id"), titulo, resumo, link, data);
    }

    private static Item montar(String guid, String titulo, String resumo, String link, Instant data) {
        if (titulo.isBlank() || link == null) return null; // sem título ou sem link aberto não tem o que mostrar
        String chave = guid != null && !guid.isBlank() ? guid.trim() : LinkNormal.normalizar(link);
        if (chave.length() > 1000) chave = chave.substring(0, 1000);
        return new Item(chave, titulo, resumo, link, data);
    }

    // ---------- XML ----------

    private static String local(Node n) {
        String l = n.getLocalName();
        return l != null ? l : n.getNodeName();
    }

    /** Texto do primeiro filho direto com esse nome local (qualquer namespace). Null se não houver. */
    private static String texto(Element pai, String nome) {
        NodeList ls = pai.getChildNodes();
        for (int i = 0; i < ls.getLength(); i++) {
            if (ls.item(i) instanceof Element c && local(c).equals(nome)) {
                String t = c.getTextContent();
                return t == null || t.isBlank() ? null : t.trim();
            }
        }
        return null;
    }

    private static void filhos(Element pai, String nome, List<Element> out) {
        NodeList ls = pai.getChildNodes();
        for (int i = 0; i < ls.getLength(); i++) if (ls.item(i) instanceof Element c && local(c).equals(nome)) out.add(c);
    }

    /** RSS 2.0 tem item dentro de channel; RSS 1.0 (RDF) tem item ao lado do channel. */
    private static void coletar(Element raiz, String nome, List<Element> out) {
        filhos(raiz, nome, out);
        NodeList ls = raiz.getChildNodes();
        for (int i = 0; i < ls.getLength(); i++) if (ls.item(i) instanceof Element c && local(c).equals("channel")) filhos(c, nome, out);
    }

    private static String primeiro(String... vs) {
        for (String v : vs) if (v != null && !v.isBlank()) return v;
        return null;
    }

    // ---------- datas ----------

    static Instant data(String s, Instant agora) {
        Instant t = tentar(s);
        if (t == null) return agora;
        // Data no futuro (relógio do site errado) vira "agora": não fixa a notícia no topo
        return t.isAfter(agora.plusSeconds(86_400)) ? agora : t;
    }

    private static Instant tentar(String s) {
        if (s == null) return null;
        String v = s.trim();
        try {
            return DateTimeFormatter.RFC_1123_DATE_TIME.parse(v, ZonedDateTime::from).toInstant();
        } catch (DateTimeParseException ignorado) { /* tenta o próximo formato */ }
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (DateTimeParseException ignorado) { /* tenta o próximo formato */ }
        try {
            return java.time.LocalDateTime.parse(v).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignorado) { /* tenta o próximo formato */ }
        try {
            return java.time.LocalDate.parse(v.length() >= 10 ? v.substring(0, 10) : v).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignorado) { /* tenta o próximo formato */ }
        try {
            // "Mon, 2 Jan 2006 15:04:05 EST" e variações sem dia da semana
            return DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss zzz", Locale.ENGLISH).parse(v.replaceFirst("^[A-Za-z]{3},\\s*", ""), ZonedDateTime::from).toInstant();
        } catch (DateTimeParseException ignorado) {
            return null;
        }
    }
}
