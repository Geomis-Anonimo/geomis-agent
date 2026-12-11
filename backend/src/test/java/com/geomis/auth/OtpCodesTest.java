package com.geomis.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OtpCodesTest {

    static final OtpCodes OTP = new OtpCodes("0123456789abcdef0123456789abcdef-teste");

    @Test
    void codigoTemSeisDigitos() {
        for (int i = 0; i < 1000; i++) assertTrue(OtpCodes.newCode().matches("\\d{6}"));
    }

    @Test
    void confereCodigoCertoEIgnoraMaiusculasNoEmail() {
        String h = OTP.hash("Voce@Gmail.com", "123456");
        assertTrue(OTP.matches("voce@gmail.com", "123456", h));
        assertFalse(OTP.matches("voce@gmail.com", "123457", h));
    }

    @Test
    void hashDeUmEmailNaoServeParaOutro() {
        String h = OTP.hash("a@gmail.com", "123456");
        assertFalse(OTP.matches("b@gmail.com", "123456", h));
    }

    @Test
    void recusaFormatoInvalido() {
        String h = OTP.hash("a@gmail.com", "123456");
        assertFalse(OTP.matches("a@gmail.com", "12345", h));
        assertFalse(OTP.matches("a@gmail.com", "12345a", h));
        assertFalse(OTP.matches("a@gmail.com", null, h));
    }

    @Test
    void segredoCurtoNaoSobe() {
        assertThrows(IllegalArgumentException.class, () -> new OtpCodes("curto"));
    }

    @Test
    void mascaraEmail() {
        assertEquals("se•••••@gmail.com", OtpCodes.mask("seu-email@gmail.com"));
    }
}
