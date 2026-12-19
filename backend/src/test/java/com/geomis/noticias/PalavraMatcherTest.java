package com.geomis.noticias;

import com.geomis.noticias.AvisoMensagem.Acerto;
import com.geomis.noticias.NoticiaStore.Item;
import com.geomis.noticias.PalavraMatcher.Palavra;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Palavra-chave (REGRAS.md 23.5) e a mensagem agrupada. */
class PalavraMatcherTest {
    @Test
    void ignoraMaiusculasEAcentos() {
        assertTrue(PalavraMatcher.contem("Nova vulnerabilidade no Java", "", "JAVA"));
        assertTrue(PalavraMatcher.contem("Segurança em foco", "", "seguranca"));
        assertTrue(PalavraMatcher.contem("SEGURANÇA", "", "Segurança"));
        assertTrue(PalavraMatcher.contem("x", "Resumo fala de ação", "acao"));
    }

    @Test
    void palavraInteira() {
        assertFalse(PalavraMatcher.contem("JavaScript ganha recurso", "", "java"));
        assertTrue(PalavraMatcher.contem("Patch para CVE-2026-1234 sai hoje", "", "CVE"));
        assertTrue(PalavraMatcher.contem("O Go 1.26 saiu", "", "go"));
        assertFalse(PalavraMatcher.contem("Google anuncia", "", "go"));
        assertTrue(PalavraMatcher.contem("Um zero   day no Chrome", "", "zero day"));
        assertTrue(PalavraMatcher.contem("(Java) é citado", "", "java"));
    }

    @Test
    void textoComCaracteresEspeciaisNaPalavraNaoQuebra() {
        assertTrue(PalavraMatcher.contem("Suporte a C++ no compilador", "", "c++"));
        assertFalse(PalavraMatcher.contem("qualquer coisa", "", "  "));
        assertFalse(PalavraMatcher.contem("qualquer coisa", "", "(["));
    }

    @Test
    void palavraComCategoriaSoValeNela() {
        var palavras = List.of(new Palavra(1, "java", 10L), new Palavra(2, "cve", null), new Palavra(3, "oscar", 99L));
        var naSeguranca = PalavraMatcher.casadas("CVE no Java", "", 10, palavras);
        assertEquals(List.of("java", "cve"), naSeguranca.stream().map(Palavra::texto).toList());
        var emOutra = PalavraMatcher.casadas("CVE no Java", "", 20, palavras);
        assertEquals(List.of("cve"), emOutra.stream().map(Palavra::texto).toList(), "java é só da categoria 10");
        assertTrue(PalavraMatcher.casadas("Oscar de melhor filme", "", 10, palavras).isEmpty(), "oscar é só da categoria 99");
        assertEquals(1, PalavraMatcher.casadas("Oscar de melhor filme", "", 99, palavras).size());
    }

    static Item item(long id, String titulo, String resumo, long cat, String fonte) {
        return new Item(id, titulo, resumo, "https://exemplo.com/" + id, 1, fonte, cat, "Cat", "EN", Instant.now(), false, false);
    }

    @Test
    void acertosEMensagemAgrupadaUmaSoPorBusca() {
        var palavras = List.of(new Palavra(1, "java", null), new Palavra(2, "cve", null), new Palavra(3, "rust", 5L));
        var cands = List.of(
                item(1, "Falha CVE-2026-1 no Java", "", 1, "The Hacker News"),
                item(2, "Cinema em alta", "sem relação", 1, "Tecnoblog"),
                item(3, "Rust 2.0", "", 1, "Rust"),      // categoria 1: palavra rust é da 5
                item(4, "Rust 2.1", "", 5, "Rust"));
        List<Acerto> acertos = AvisoService.acertos(cands, palavras);
        assertEquals(List.of(1L, 4L), acertos.stream().map(Acerto::noticiaId).toList());

        var msgs = AvisoMensagem.porBusca(acertos);
        assertEquals(1, msgs.size(), "modo padrão: uma mensagem por busca");
        assertEquals("• [java, cve] Falha CVE-2026-1 no Java — The Hacker News\n• [rust] Rust 2.1 — Rust", msgs.get(0).corpo());
        assertTrue(msgs.get(0).titulo().contains("2 novidades"));
    }

    @Test
    void semResultadoNaoEnviaNada() {
        assertTrue(AvisoMensagem.porBusca(List.of()).isEmpty());
        assertTrue(AvisoMensagem.porNoticia(List.of()).isEmpty());
        assertTrue(AvisoMensagem.montar("busca", List.of()).isEmpty());
        assertTrue(AvisoService.acertos(List.of(item(1, "Nada a ver", "", 1, "X")), List.of(new Palavra(1, "java", null))).isEmpty());
    }

    @Test
    void modoUmaMensagemPorNoticia() {
        List<Acerto> acertos = List.of(new Acerto(1, "A", "F1", List.of("java")), new Acerto(2, "B", "F2", List.of("cve")));
        var msgs = AvisoMensagem.montar("noticia", acertos);
        assertEquals(2, msgs.size());
        assertEquals("• [cve] B — F2", msgs.get(1).corpo());
        // muitas notícias: limita e avisa o resto numa mensagem final
        List<Acerto> muitas = new java.util.ArrayList<>();
        for (int i = 0; i < 25; i++) muitas.add(new Acerto(i, "T" + i, "F", List.of("java")));
        var limitado = AvisoMensagem.porNoticia(muitas);
        assertEquals(AvisoMensagem.MAX_MENSAGENS_POR_NOTICIA + 1, limitado.size());
        assertTrue(limitado.get(limitado.size() - 1).corpo().contains("mais 15"));
    }

    @Test
    void mensagemAgrupadaTemLimiteDeLinhas() {
        List<Acerto> muitas = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) muitas.add(new Acerto(i, "T" + i, "F", List.of("java")));
        String corpo = AvisoMensagem.porBusca(muitas).get(0).corpo();
        assertEquals(AvisoMensagem.MAX_LINHAS + 1, corpo.split("\n").length);
        assertTrue(corpo.contains("e mais 60"));
    }
}
