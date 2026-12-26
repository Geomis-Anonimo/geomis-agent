package com.geomis.metricas;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class HealthControllerTest {
    @Test
    void devolveSoStatusEVersaoENaoRepeteOTesteDoBanco() {
        SaudeSistema saude = mock(SaudeSistema.class);
        when(saude.bancoResponde()).thenReturn(true);
        var c = new HealthController(saude);
        var r = c.health();
        assertEquals(200, r.getStatusCode().value());
        assertEquals(Set.of("status", "versao"), r.getBody().keySet());
        c.health();
        verify(saude, times(1)).bancoResponde();
    }

    @Test
    void semBancoResponde503() {
        SaudeSistema saude = mock(SaudeSistema.class);
        var r = new HealthController(saude).health();
        assertEquals(503, r.getStatusCode().value());
        assertEquals("erro", r.getBody().get("status"));
    }
}
