package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JanelaTest {
    // 2026-01-05 é segunda-feira. São Paulo = UTC-3 (sem horário de verão).
    static Instant sp(String diaHora) { return Instant.parse(diaHora.replace(' ', 'T') + ":00-03:00"); }

    final Janela todosOsDias = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "America/Sao_Paulo");

    @Test
    void sempreLigadoNuncaFecha() {
        assertTrue(Janela.SEMPRE.aberta(sp("2026-01-05 03:00")));
        assertEquals("", Janela.SEMPRE.voltaAs(sp("2026-01-05 03:00")));
    }

    @Test
    void dentroEForaDaJanelaNoFusoCerto() {
        assertTrue(todosOsDias.aberta(sp("2026-01-05 06:00")), "início é inclusivo");
        assertTrue(todosOsDias.aberta(sp("2026-01-05 21:59")));
        assertFalse(todosOsDias.aberta(sp("2026-01-05 22:00")), "fim é exclusivo");
        assertFalse(todosOsDias.aberta(sp("2026-01-05 05:59")));
        assertEquals("fora da janela, volta às 06:00", todosOsDias.mensagemFora(sp("2026-01-05 23:30")));
        assertEquals("06:00", todosOsDias.voltaAs(sp("2026-01-05 03:00")));
    }

    @Test
    void usaOFusoDaJanelaENaoOServidor() {
        Janela utc = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "06:00", "22:00", "UTC");
        Instant t = Instant.parse("2026-01-05T05:00:00Z"); // 05h UTC (02h em São Paulo)
        assertFalse(utc.aberta(t));
        assertFalse(todosOsDias.aberta(t));
        Instant t2 = Instant.parse("2026-01-05T09:00:00Z"); // 09h UTC, 06h em São Paulo
        assertTrue(utc.aberta(t2));
        assertTrue(todosOsDias.aberta(t2));
    }

    @Test
    void diasDaSemana() {
        Janela util = Janela.de(true, List.of(1, 2, 3, 4, 5), "08:00", "18:00", "America/Sao_Paulo");
        assertTrue(util.aberta(sp("2026-01-09 10:00")), "sexta");
        assertFalse(util.aberta(sp("2026-01-10 10:00")), "sábado");
        assertEquals("08:00 (seg)", util.voltaAs(sp("2026-01-09 19:00")), "sexta à noite volta na segunda");
        assertEquals("08:00", util.voltaAs(sp("2026-01-05 19:00")), "segunda à noite volta amanhã");
    }

    @Test
    void janelaQueAtravessaAMeiaNoite() {
        Janela noite = Janela.de(true, List.of(1, 2, 3, 4, 5, 6, 7), "22:00", "06:00", "America/Sao_Paulo");
        assertTrue(noite.aberta(sp("2026-01-05 23:00")));
        assertTrue(noite.aberta(sp("2026-01-06 02:00")));
        assertFalse(noite.aberta(sp("2026-01-06 12:00")));
    }

    @Test
    void validaEntrada() {
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(), "06:00", "22:00", null));
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(1), "06:00", "06:00", null));
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(1), "25:00", "22:00", null));
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(1), "6:00", "22:00", null));
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(8), "06:00", "22:00", null));
        assertThrows(BusinessException.class, () -> Janela.de(true, List.of(1), "06:00", "22:00", "Marte/Olympus"));
        assertEquals("America/Sao_Paulo", Janela.de(false, null, null, null, null).fuso());
    }
}
