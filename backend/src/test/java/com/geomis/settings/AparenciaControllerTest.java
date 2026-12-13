package com.geomis.settings;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AparenciaControllerTest {
    @Test
    void aceitaPresetCorLivreEVazio() {
        assertEquals("creme", AparenciaController.limpo(" creme "));
        assertEquals("#aabbcc", AparenciaController.limpo("#AABBCC"));
        assertEquals("", AparenciaController.limpo(null));
        assertEquals("", AparenciaController.limpo(""));
    }

    @Test
    void recusaValorQueNaoECor() {
        for (String ruim : new String[]{"red;}", "#fff", "<b>", "url(x)", "#gggggg", "A B"})
            assertThrows(BusinessException.class, () -> AparenciaController.limpo(ruim), ruim);
    }
}
