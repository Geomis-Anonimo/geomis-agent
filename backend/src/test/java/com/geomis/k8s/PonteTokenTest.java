package com.geomis.k8s;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PonteTokenTest {
    @Test
    void geraTokenUnicoComHashEFim() {
        String a = PonteToken.gerar(), b = PonteToken.gerar();
        assertNotEquals(a, b);
        assertTrue(PonteToken.formatoValido(a));
        assertEquals(64, PonteToken.hash(a).length());
        assertNotEquals(a, PonteToken.hash(a));
        assertTrue(a.endsWith(PonteToken.fim(a)));
    }

    @Test
    void formatoInvalidoEhRecusado() {
        assertFalse(PonteToken.formatoValido(null));
        assertFalse(PonteToken.formatoValido("geo_pt_curto"));
        assertFalse(PonteToken.formatoValido("x".repeat(71)));
        assertFalse(PonteToken.formatoValido("geo_pt_" + "Z".repeat(64)));
    }
}
