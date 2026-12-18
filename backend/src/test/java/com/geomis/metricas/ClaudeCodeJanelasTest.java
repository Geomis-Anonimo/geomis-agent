package com.geomis.metricas;

import com.geomis.metricas.ClaudeCodeJanelas.Evento;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClaudeCodeJanelasTest {
    private static Instant t(String hhmm) { return Instant.parse("2026-03-10T" + hhmm + ":00Z"); }

    @Test
    void sessaoComecaNaPrimeiraMensagemEResetaDepoisDe5Horas() {
        List<Evento> ev = List.of(new Evento(t("08:00"), 100, false), new Evento(t("09:30"), 50, false), new Evento(t("14:00"), 70, false));
        // 14:00 já é depois de 08:00 + 5 h: nova sessão
        var s = ClaudeCodeJanelas.sessao(ev, t("15:00"));
        assertEquals(t("14:00"), s.inicio());
        assertEquals(t("19:00"), s.reset());
        assertEquals(70, s.tokens());
        assertTrue(s.ativa());
        // passou do reset: a sessão aparece como encerrada
        assertFalse(ClaudeCodeJanelas.sessao(ev, t("20:00")).ativa());
        assertNull(ClaudeCodeJanelas.sessao(List.of(), t("20:00")));
    }

    @Test
    void sessaoSomaAsMensagensDaMesmaJanela() {
        List<Evento> ev = List.of(new Evento(t("08:00"), 100, false), new Evento(t("11:00"), 50, true));
        var s = ClaudeCodeJanelas.sessao(ev, t("12:00"));
        assertEquals(150, s.tokens());
        assertEquals(t("13:00"), s.reset());
    }

    @Test
    void ultimoResetSemanal() {
        ZoneId utc = ZoneId.of("UTC");
        // 10/03/2026 é terça. Reset às segundas 09:00: o último foi 09/03 09:00
        assertEquals(Instant.parse("2026-03-09T09:00:00Z"), ClaudeCodeJanelas.ultimoResetSemanal(t("12:00"), DayOfWeek.MONDAY, 9, utc));
        // reset às terças 15:00 e ainda são 12:00: o último foi terça passada
        assertEquals(Instant.parse("2026-03-03T15:00:00Z"), ClaudeCodeJanelas.ultimoResetSemanal(t("12:00"), DayOfWeek.TUESDAY, 15, utc));
    }

    @Test
    void somaDaSemanaSeparaOpus() {
        List<Evento> ev = List.of(new Evento(t("08:00"), 100, false), new Evento(t("09:00"), 40, true));
        Instant ini = Instant.parse("2026-03-09T00:00:00Z");
        assertEquals(140, ClaudeCodeJanelas.tokensDesde(ev, ini, t("10:00"), false));
        assertEquals(40, ClaudeCodeJanelas.tokensDesde(ev, ini, t("10:00"), true));
        assertEquals(0, ClaudeCodeJanelas.tokensDesde(ev, t("09:30"), t("10:00"), false));
    }

    @Test
    void projecaoAvisaQuandoEsgotaAntesDoReset() {
        Instant inicio = t("08:00"), reset = t("13:00"), agora = t("09:00");
        // 500 de 1000 em 1 h: esgota em mais 1 h (10:00), antes do reset
        var p = ClaudeCodeJanelas.projetar(500, 1000, inicio, reset, agora);
        assertEquals(t("10:00"), p.esgotaEm());
        assertTrue(p.antesDoReset());
        // ritmo menor: 100 em 1 h, esgota em 9 h, depois do reset
        assertFalse(ClaudeCodeJanelas.projetar(100, 1000, inicio, reset, agora).antesDoReset());
        // sem limite configurado ou sem uso: não projeta
        assertNull(ClaudeCodeJanelas.projetar(500, 0, inicio, reset, agora));
        assertNull(ClaudeCodeJanelas.projetar(0, 1000, inicio, reset, agora));
    }

    @Test
    void leitorUsaSoNumerosEIgnoraRepetidas() {
        String linha = "{\"type\":\"assistant\",\"timestamp\":\"2026-03-10T08:00:00.000Z\",\"requestId\":\"r1\",\"message\":{\"id\":\"m1\",\"model\":\"claude-opus-4\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"conteudo que nunca deve ser lido\"}],\"usage\":{\"input_tokens\":10,\"output_tokens\":20,\"cache_creation_input_tokens\":5,\"cache_read_input_tokens\":999}}}";
        var vistos = new HashSet<String>();
        Evento e = ClaudeCodeLeitor.evento(linha, vistos);
        assertEquals(35, e.tokens()); // leitura de cache não conta
        assertTrue(e.opus());
        assertNull(ClaudeCodeLeitor.evento(linha, vistos)); // mesma mensagem repetida no registro
        assertNull(ClaudeCodeLeitor.evento("isso não é json", vistos));
    }

    @Test
    void semAcessoAPastaDizOMotivo(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var l = new ClaudeCodeLeitor(dir.resolve("nao-existe")).ler(Instant.now(), 8);
        assertTrue(l.eventos().isEmpty());
        assertTrue(l.motivoSemDados().contains("não tem acesso"));
    }

    @Test
    void leArquivoDeRegistro(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        String ts = Instant.now().minusSeconds(60).toString();
        java.nio.file.Files.writeString(dir.resolve("a.jsonl"),
                "{\"timestamp\":\"" + ts + "\",\"message\":{\"id\":\"x\",\"model\":\"claude-sonnet\",\"usage\":{\"input_tokens\":1,\"output_tokens\":2}}}\n");
        var l = new ClaudeCodeLeitor(dir).ler(Instant.now(), 8);
        assertEquals(1, l.eventos().size());
        assertEquals(3, l.eventos().get(0).tokens());
        assertNull(l.motivoSemDados());
    }
}
