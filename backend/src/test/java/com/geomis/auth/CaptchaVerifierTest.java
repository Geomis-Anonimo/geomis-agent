package com.geomis.auth;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CaptchaVerifierTest {

    @Test
    void semChaveFicaDesligado() {
        CaptchaVerifier c = new CaptchaVerifier("");
        assertFalse(c.ligado());
        assertTrue(c.confere(null, null), "desligado: o login segue com senha + código");
    }

    @Test
    void ligadoRecusaTokenVazioOuGrandeSemChamarACloudflare() {
        CaptchaVerifier c = new CaptchaVerifier("segredo-de-teste");
        assertTrue(c.ligado());
        assertFalse(c.confere(null, null));
        assertFalse(c.confere("  ", null));
        assertFalse(c.confere("x".repeat(CaptchaVerifier.MAX_TOKEN + 1), null));
    }

    @Test
    void respostaDaCloudflare() {
        assertTrue(CaptchaVerifier.valido(Map.of("success", true, "action", "login")));
        assertTrue(CaptchaVerifier.valido(Map.of("success", true)));
        assertFalse(CaptchaVerifier.valido(Map.of("success", false, "action", "login")));
        assertFalse(CaptchaVerifier.valido(Map.of("success", true, "action", "outro-widget")), "token de outro widget");
        assertFalse(CaptchaVerifier.valido(Map.of("success", "true")));
        assertFalse(CaptchaVerifier.valido(null));
    }
}
