package com.geomis.metricas;

import com.geomis.metricas.FaixaNormal.Avaliacao;
import com.geomis.metricas.FaixaNormal.Faixa;
import com.geomis.metricas.FaixaNormal.Limites;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class FaixaNormalTest {
    // valores 10, 12, 8, 10 → média 10, desvio √2
    private final Faixa faixa = FaixaNormal.de(4, 40, 100 + 144 + 64 + 100);

    @Test
    void calculaMediaEDesvio() {
        assertEquals(10, faixa.media(), 1e-9);
        assertEquals(Math.sqrt(2), faixa.desvio(), 1e-9);
        assertEquals(0, FaixaNormal.de(0, 0, 0).n());
    }

    @Test
    void foraDeTresDesviosEAnomalia() {
        double limite = 10 + 3 * Math.sqrt(2);
        // desvio mínimo (5% da média) = 0,5 < √2: vale o desvio real
        assertFalse(FaixaNormal.avaliar(limite - 0.1, faixa, Limites.NENHUM, 3).fora());
        Avaliacao a = FaixaNormal.avaliar(32, faixa, Limites.NENHUM, 3);
        assertTrue(a.fora());
        assertTrue(a.acima());
        assertEquals("faixa", a.base());
        assertEquals(3.2, a.razao(), 1e-9);
        assertEquals("3,2× acima do normal", FaixaNormal.comparacao(a));
    }

    @Test
    void abaixoDaFaixaTambemConta() {
        Avaliacao a = FaixaNormal.avaliar(2, faixa, Limites.NENHUM, 3);
        assertTrue(a.fora());
        assertFalse(a.acima());
        assertEquals("0,2× do normal (abaixo)", FaixaNormal.comparacao(a));
    }

    @Test
    void serieMuitoEstavelNaoViraAnomaliaPorOscilacaoMinima() {
        Faixa plana = FaixaNormal.de(100, 1000, 10000); // desvio 0
        assertFalse(FaixaNormal.avaliar(10.2, plana, Limites.NENHUM, 3).fora());
        assertTrue(FaixaNormal.avaliar(14, plana, Limites.NENHUM, 3).fora());
    }

    @Test
    void semFaixaProntaValemSoOsLimitesFixos() {
        Limites l = new Limites(null, 90.0);
        Avaliacao ok = FaixaNormal.avaliar(80, null, l, 3);
        assertFalse(ok.fora());
        assertEquals("limite", ok.base());
        assertEquals("atencao", FaixaNormal.avaliar(95, null, l, 3).severidade());
        assertEquals("erro", FaixaNormal.avaliar(150, null, l, 3).severidade());
        assertFalse(FaixaNormal.avaliar(9999, null, Limites.NENHUM, 3).fora());
    }

    @Test
    void severidadeSobeComADistancia() {
        assertEquals("info", FaixaNormal.avaliar(10 + 3.5 * Math.sqrt(2), faixa, Limites.NENHUM, 3).severidade());
        assertEquals("atencao", FaixaNormal.avaliar(10 + 5 * Math.sqrt(2), faixa, Limites.NENHUM, 3).severidade());
        assertEquals("erro", FaixaNormal.avaliar(10 + 7 * Math.sqrt(2), faixa, Limites.NENHUM, 3).severidade());
    }

    @Test
    void soViraAnomaliaDepoisDeTresMinutosSeguidosForaDaFaixa() {
        Persistencia p = new Persistencia();
        Instant t0 = Instant.parse("2026-01-01T10:00:00Z");
        Duration tres = Duration.ofMinutes(3);
        assertFalse(p.confirmada("s", true, t0, tres));
        assertFalse(p.confirmada("s", true, t0.plusSeconds(90), tres));
        assertTrue(p.confirmada("s", true, t0.plusSeconds(180), tres));
        // voltou ao normal: zera e recomeça a contar
        assertFalse(p.confirmada("s", false, t0.plusSeconds(210), tres));
        assertFalse(p.confirmada("s", true, t0.plusSeconds(240), tres));
        assertFalse(p.confirmada("s", true, t0.plusSeconds(300), tres));
        assertTrue(p.confirmada("s", true, t0.plusSeconds(420), tres));
    }

    @Test
    void sessoesDeSeriesDiferentesNaoSeMisturam() {
        Persistencia p = new Persistencia();
        Instant t0 = Instant.parse("2026-01-01T10:00:00Z");
        p.confirmada("a", true, t0, Duration.ofMinutes(3));
        assertFalse(p.confirmada("b", true, t0.plusSeconds(200), Duration.ofMinutes(3)));
    }
}
