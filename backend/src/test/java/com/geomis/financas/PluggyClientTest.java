package com.geomis.financas;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;

import static com.geomis.financas.PluggyFalsa.lista;
import static com.geomis.financas.PluggyFalsa.ok;
import static org.junit.jupiter.api.Assertions.*;

class PluggyClientTest {
    static final PluggyClient.Credencial CRED = new PluggyClient.Credencial("cliente-de-teste", "segredo-de-teste-123");
    static final LocalDate DESDE = LocalDate.of(2026, 10, 4);
    final PluggyFalsa falsa = new PluggyFalsa();
    final PluggyClient pluggy = falsa.cliente();

    static String tx(String id, String data, String valor, String tipo, String status) {
        return "{\"id\":\"" + id + "\",\"date\":\"" + data + "\",\"amount\":" + valor + ",\"type\":\"" + tipo + "\",\"status\":\""
                + status + "\",\"description\":\"" + id + "\"}";
    }

    @Test
    void apiKeyFicaEmMemoriaERenovaQuandoVence() {
        pluggy.contas("a", CRED, "item");
        pluggy.contas("a", CRED, "item");
        assertEquals(1, falsa.logins);
        falsa.agora = falsa.agora.plus(Duration.ofHours(2));
        pluggy.contas("a", CRED, "item");
        assertEquals(2, falsa.logins);
        pluggy.contas("b", CRED, "item");
        assertEquals(3, falsa.logins, "cada usuário tem a própria apiKey");
    }

    @Test
    void renovaQuandoDa401() {
        falsa.responder("/accounts", new PluggyClient.Resposta(401, "{}", null), ok(lista()));
        assertTrue(pluggy.contas("a", CRED, "item").isEmpty());
        assertEquals(2, falsa.logins);
    }

    @Test
    void credencialRecusadaNaoVazaOSegredoNoErro() {
        falsa.responder("/auth", new PluggyClient.Resposta(401, "{\"message\":\"segredo-de-teste-123\"}", null));
        PluggyException e = assertThrows(PluggyException.class, () -> pluggy.testar("a", CRED));
        assertFalse(e.getMessage().contains(CRED.clientSecret()));
        assertFalse(CRED.toString().contains(CRED.clientSecret()));
    }

    @Test
    void segueOCursorAteOFim() {
        falsa.responder("/v2/transactions", ok("{\"results\":[" + tx("t1", "2027-01-02T00:00:00.000Z", "-54.90", "DEBIT", "PENDING")
                + "],\"next\":\"?accountId=c&after=abc\"}"));
        falsa.responder("/v2/transactions?accountId=c&after=abc", ok("{\"results\":[" + tx("t2", "2026-12-30T01:00:00.000Z", "9500.00", "CREDIT", "POSTED")
                + "],\"next\":null}"));
        var r = pluggy.transacoes("a", CRED, "c", DESDE);
        assertEquals(2, r.size());
        assertTrue(falsa.chamadas.contains("GET /v2/transactions?accountId=c&dateFrom=2026-10-04"));
        assertTrue(falsa.chamadas.contains("GET /v2/transactions?accountId=c&after=abc"));
        var t1 = r.get(0);
        assertEquals(5490, t1.valorCents());
        assertEquals("SAIDA", t1.sentido());
        assertEquals("PENDENTE", t1.status());
        assertEquals(LocalDate.of(2027, 1, 2), t1.data(), "meia-noite UTC é só a data: não volta um dia");
        assertNull(t1.momento());
        assertEquals(LocalDate.of(2026, 12, 29), r.get(1).data(), "com hora, vale o fuso de São Paulo");
        assertEquals("ENTRADA", r.get(1).sentido());
    }

    @Test
    void compraNoCartaoVemPositivaEESaida() {
        falsa.responder("/v2/transactions", ok("{\"results\":[" + tx("t", "2026-12-30", "389.00", "DEBIT", "POSTED") + "]}"));
        assertEquals("SAIDA", pluggy.transacoes("a", CRED, "c", DESDE).get(0).sentido());
    }

    @Test
    void respeitaRetryAfterEDesisteDepoisDeAlgumasTentativas() {
        var limite = new PluggyClient.Resposta(429, "", "7");
        falsa.responder("/accounts", limite, ok(lista()));
        pluggy.contas("a", CRED, "item");
        assertEquals(java.util.List.of(7000L), falsa.esperas);
        falsa.responder("/accounts", limite);
        assertEquals(429, assertThrows(PluggyException.class, () -> pluggy.contas("a", CRED, "item")).status());
        assertEquals(60_000, PluggyClient.esperaMs("900", 1));
        assertEquals(4_000, PluggyClient.esperaMs(null, 2));
    }

    @Test
    void contasEmCentavosComNumeroMascaradoEBloqueado() {
        falsa.responder("/accounts", ok(lista("{\"id\":\"c1\",\"type\":\"BANK\",\"subtype\":\"CHECKING_ACCOUNT\",\"name\":\"Conta\","
                + "\"number\":\"0001/12345-6\",\"balance\":4382.17,\"bankData\":{\"closingBalance\":4502.17}}")));
        var c = pluggy.contas("a", CRED, "item").get(0);
        assertEquals(438217, c.saldoCents());
        assertEquals(12000, c.bloqueadoCents());
        assertEquals("3456", c.numero());
    }
}
