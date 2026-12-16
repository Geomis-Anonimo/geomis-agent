package com.geomis.agent;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TesteDeConexaoTest {
    @Test
    void mandaProvedorEChaveParaOAgenteEDevolveOResultado() {
        AtomicReference<Map<String, Object>> visto = new AtomicReference<>();
        TesteDeConexao t = new TesteDeConexao(corpo -> {
            visto.set(corpo);
            return new TesteDeConexao.Resultado(true, "ok", 200, "Conectado");
        });
        TesteDeConexao.Resultado r = t.testar("gemini", "chave-de-teste-123456789", null, null);
        assertTrue(r.ok());
        assertEquals("gemini", visto.get().get("provider"));
        assertFalse(visto.get().containsKey("baseUrl"));
    }

    @Test
    void agenteForaDoArNaoVazaAChaveNaMensagem() {
        String chave = "chave-secreta-1234567890";
        TesteDeConexao t = new TesteDeConexao(corpo -> { throw new IllegalStateException("falhou com " + chave); });
        TesteDeConexao.Resultado r = t.testar("openai", chave, null, null);
        assertFalse(r.ok());
        assertFalse(r.message().contains(chave));
    }

    @Test
    void respostaVaziaViraFalha() {
        TesteDeConexao t = new TesteDeConexao(corpo -> null);
        assertFalse(t.testar("claude", "chave-de-teste-123456789", null, null).ok());
    }
}
