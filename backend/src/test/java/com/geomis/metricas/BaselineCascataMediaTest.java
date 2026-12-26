package com.geomis.metricas;

import com.geomis.metricas.AnomaliaService.Anomalia;
import com.geomis.metricas.UsoIaStore.LinhaHora;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BaselineCascataMediaTest {
    private static final ZoneId ZONA = ZoneId.of("America/Sao_Paulo");
    /** Sexta, 18/12/2026, 23h em São Paulo. */
    private static final Instant SEXTA = Instant.parse("2026-12-19T02:00:00Z");

    private static Baseline.Hora hora(Instant inicio, double valor) {
        return new Baseline.Hora(inicio, 120, valor * 120, valor * valor * 120);
    }

    private static Instant semanasAntes(Instant i, int s) {
        return i.minus(7L * s, ChronoUnit.DAYS);
    }

    @Test
    void umaUnicaSemanaNaoFormaFaixaMesmoComMuitasLeituras() {
        var horas = new ArrayList<>(List.of(hora(semanasAntes(SEXTA, 1), 10), hora(SEXTA, 99)));
        assertNull(Baseline.faixa(horas, SEXTA.plusSeconds(600), 4, 3, ZONA));
        horas.add(hora(semanasAntes(SEXTA, 2), 10));
        horas.add(hora(semanasAntes(SEXTA, 3), 10));
        var f = Baseline.faixa(horas, SEXTA.plusSeconds(600), 4, 3, ZONA);
        assertEquals(10, f.media(), 1e-9); // a hora em andamento (99) não entra
    }

    @Test
    void feriadoUsaOsDomingos() {
        Instant natal = SEXTA.plus(7, ChronoUnit.DAYS);
        Instant domingo = natal.minus(5, ChronoUnit.DAYS);
        var horas = List.of(hora(domingo, 5), hora(semanasAntes(domingo, 1), 5), hora(semanasAntes(domingo, 2), 5),
                hora(SEXTA, 80), hora(semanasAntes(SEXTA, 1), 80), hora(semanasAntes(SEXTA, 2), 80));
        assertEquals(5, Baseline.faixa(horas, natal, 4, 3, ZONA).media(), 1e-9);
        assertTrue(Feriados.eh(LocalDate.of(2026, 12, 25)));
        assertEquals(LocalDate.of(2026, 4, 5), Feriados.pascoa(2026));
        assertTrue(Feriados.eh(LocalDate.of(2026, 2, 17))); // terça de Carnaval
        assertFalse(Feriados.eh(LocalDate.of(2026, 12, 18)));
    }

    @Test
    void direcaoPisoEVolumeMinimo() {
        var faixa = FaixaNormal.de(120, 120 * 2, 120 * 4); // média 2, sem variação
        var cpu = Series.achar("servidor.cpu").orElseThrow();
        assertFalse(FaixaNormal.avaliar(0, faixa, cpu.fixos(), 3, cpu.regra()).fora()); // queda não é problema
        assertFalse(FaixaNormal.avaliar(30, faixa, cpu.fixos(), 3, cpu.regra()).fora()); // abaixo do volume mínimo
        assertTrue(FaixaNormal.avaliar(60, faixa, cpu.fixos(), 3, cpu.regra()).fora());
        var alta = FaixaNormal.de(120, 120 * 60, 120 * 3600);
        assertFalse(FaixaNormal.avaliar(70, alta, cpu.fixos(), 3, cpu.regra()).fora()); // piso de desvio 5: teto 75
    }

    private static Anomalia anomalia(long id, String serie, String no, String severidade, Instant inicio) {
        return new Anomalia(id, serie, no, serie, "", severidade, "aberta", 1, null, null, "faixa", "", null, inicio, null, null, null, null,
                severidade, null);
    }

    @Test
    void cascataBancoApiClienteViraUmProblemaSo() {
        var l = Cascata.agrupar(List.of(
                anomalia(3, "app.req_min", "cliente", "aviso", SEXTA.plusSeconds(120)),
                anomalia(2, "app.p95_ms", "api", "critico", SEXTA.plusSeconds(60)),
                anomalia(1, "db.conexoes", "banco", "aviso", SEXTA),
                anomalia(4, "app.erros_5xx", "api", "aviso", SEXTA.plusSeconds(3600))));
        assertEquals(1L, l.get(0).raizId());
        assertEquals(1L, l.get(1).raizId());
        assertNull(l.get(2).raizId());
        assertNull(l.get(3).raizId()); // uma hora depois: outro problema
        assertEquals(2, Cascata.problemasAbertos(l));
        // o incidente leva a gravidade do item mais grave
        assertEquals("critico", l.get(2).gravidadeIncidente());
        assertEquals(1, Cascata.problemasAbertos(l, "critico"));
        assertEquals(1, Cascata.problemasAbertos(l, "aviso"));
        assertTrue(Cascata.cobertaPeloIncidente(3, l, java.util.Set.of()));
        assertFalse(Cascata.cobertaPeloIncidente(2, l, java.util.Set.of())); // mais grave que a origem: avisa
        assertTrue(Cascata.cobertaPeloIncidente(3, l, java.util.Set.of(2L)));
        assertFalse(Cascata.cobertaPeloIncidente(1, l, java.util.Set.of()));
    }

    private static LinhaHora uso(String instante, long tokens, double custo) {
        return new LinhaHora("openai", "m", "chat", Instant.parse(instante), 1, 0, tokens, 0, custo, false);
    }

    @Test
    void mediaDiariaIgnoraHojeEProjetaOMes() {
        Instant agora = Instant.parse("2026-12-26T15:00:00Z");
        var r = MediaDiaria.calcular(List.of(uso("2026-12-24T15:00:00Z", 300, 3), uso("2026-12-25T15:00:00Z", 100, 1),
                uso("2026-12-26T13:00:00Z", 400, 4)), agora, ZONA);
        assertEquals(2, r.dias7());
        assertEquals(200, r.total().media7().tokens(), 1e-9);
        assertEquals(2.0, r.total().vezes7(), 1e-9);
        assertEquals(800, r.mes().tokens(), 1e-9);
        assertEquals(800 + 200 * 5, r.projecaoMes().tokens(), 1e-9); // faltam 5 dias em dezembro
        assertEquals("openai", r.provedores().get(0).nome());
    }

    @Test
    void semHistoricoNaoInventaMediaNemProjecao() {
        var r = MediaDiaria.calcular(List.of(), Instant.parse("2026-12-26T15:00:00Z"), ZONA);
        assertNull(r.projecaoMes());
        assertNull(r.total().vezes7());
        assertTrue(r.provedores().isEmpty());
    }
}
