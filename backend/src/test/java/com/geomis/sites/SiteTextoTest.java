package com.geomis.sites;

import com.geomis.sites.SiteTexto.Edicao;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Leitura em partes, busca e edição exata dos arquivos de site (REGRAS.md 15.2). */
class SiteTextoTest {

    @Test
    void parteNoMeioDoArquivo() {
        String c = "a".repeat(20_000) + "MEIO" + "b".repeat(20_000);
        var p = SiteTexto.parte(c, 20_000L, 4L);
        assertEquals("MEIO", p.texto());
        assertEquals(20_000, p.inicio());
        assertEquals(20_004, p.fim());
        assertEquals(40_004, p.total());
        assertEquals(SiteTexto.PAGINA, SiteTexto.parte(c, null, null).texto().length());
        assertEquals(SiteTexto.PAGINA, SiteTexto.parte(c, 0L, 1_000_000L).texto().length(), "nunca passa da página");
        assertEquals("", SiteTexto.parte(c, Long.MAX_VALUE, null).texto());
        assertTrue(SiteTexto.parte(c, 36_000L, null).texto().endsWith("b"), "alcança o final");
    }

    @Test
    void variasEdicoesEmOrdem() {
        String r = SiteTexto.editar("<nav>Início</nav><p>x</p>", List.of(
                new Edicao("<nav>Início</nav>", "<nav>Início Andamento</nav>"),
                new Edicao("Andamento</nav>", "Andamento Fluxos</nav>"), // só existe depois da primeira
                new Edicao("<p>x</p>", "")));
        assertEquals("<nav>Início Andamento Fluxos</nav>", r);
    }

    @Test
    void trechoNaoEncontrado() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> SiteTexto.editar("abc", List.of(new Edicao("a", "z"), new Edicao("nada", "x"))));
        assertTrue(e.getMessage().contains("Edição 2 de 2"), e.getMessage());
        assertTrue(e.getMessage().contains("0 vez(es)"), e.getMessage());
    }

    @Test
    void trechoDuplicadoOuSobreposto() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> SiteTexto.editar("<li></li><li></li><li></li>", List.of(new Edicao("<li></li>", ""))));
        assertTrue(e.getMessage().contains("3 vez(es)"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> SiteTexto.editar("aaa", List.of(new Edicao("aa", "b"))));
        assertThrows(IllegalArgumentException.class, () -> SiteTexto.editar("a", List.of(new Edicao("", "b"))));
        assertThrows(IllegalArgumentException.class, () -> SiteTexto.editar("a", List.of()));
    }

    @Test
    void aceitaOTrechoComoOEnvelopeMostrou() {
        assertEquals("x = y >>> 2;", SiteTexto.editar("x = y >>> 1;", List.of(new Edicao("y ››› 1", "y ››› 2"))));
    }

    @Test
    void buscaEmVariosArquivosComPosicaoEContexto() {
        var b = new SiteTexto.Busca("tabs-top");
        b.arquivo("a.html", "<div class=\"tabs-top\">A</div>");
        b.arquivo("b.html", "nada");
        b.arquivo("c.html", "tabs-top e tabs-top");
        String r = b.resultado();
        assertTrue(r.startsWith("3 ocorrência(s)."), r);
        assertTrue(r.contains("a.html · posição 12"), r);
        assertTrue(r.contains("c.html · posição 11"), r);
        assertFalse(r.contains("b.html"));
    }

    @Test
    void buscaComMuitasOcorrenciasNaoEstoura() {
        var b = new SiteTexto.Busca("x");
        b.arquivo("a.txt", "x".repeat(100_000));
        String r = b.resultado();
        assertTrue(r.startsWith("100000 ocorrência(s), mostrando 50"), r.substring(0, 60));
        assertTrue(r.length() <= SiteTexto.PAGINA);
    }
}
