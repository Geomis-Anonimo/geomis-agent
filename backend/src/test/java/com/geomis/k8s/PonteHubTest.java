package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class PonteHubTest {
    Instant agora = Instant.parse("2026-01-01T10:00:00Z");

    PonteHub hub() {
        PonteHub h = new PonteHub();
        h.relogio(() -> agora);
        return h;
    }

    PonteHub.Pedido pedido(String verbo) {
        return new PonteHub.Pedido(UUID.randomUUID().toString(), verbo, "pods", "prod", "p1", Map.of());
    }

    @Test
    void ponteOfflineRecusaLeituraNaHora() {
        PonteHub h = hub();
        var e = assertThrows(BusinessException.class, () -> h.chamar(1, pedido("get"), Duration.ofSeconds(1)));
        assertEquals(503, e.status().value());
        h.visto(1, 12);
        assertTrue(h.estado(1).conectada());
        assertEquals(12, h.estado(1).pingMs());
        agora = agora.plusSeconds(60);
        assertFalse(h.estado(1).conectada());
        assertThrows(BusinessException.class, () -> h.chamar(1, pedido("get"), Duration.ofSeconds(1)));
    }

    @Test
    void reconectaDepoisDeFicarOffline() {
        PonteHub h = hub();
        assertTrue(h.visto(1, null));
        agora = agora.plusSeconds(120);
        assertFalse(h.estado(1).conectada());
        assertTrue(h.visto(1, 30), "voltar do offline é detectado");
        assertTrue(h.estado(1).conectada());
    }

    @Test
    void verboDeEscritaEhRecusadoAntesDeEnfileirar() throws Exception {
        PonteHub h = hub();
        h.visto(1, null);
        for (String v : List.of("delete", "create", "patch", "update", "exec")) {
            var e = assertThrows(BusinessException.class, () -> h.chamar(1, pedido(v), Duration.ofSeconds(1)), v);
            assertEquals(403, e.status().value());
        }
        assertTrue(h.aguardar(1, Duration.ofMillis(50)).isEmpty(), "nada foi enfileirado");
    }

    @Test
    void pedidoVaiParaAPonteERespostaVoltaEIgnoraOutroCluster() throws Exception {
        PonteHub h = hub();
        h.visto(1, null);
        h.visto(2, null);
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            PonteHub.Pedido p = pedido("get");
            Future<PonteHub.Resposta> f = ex.submit(() -> h.chamar(1, p, Duration.ofSeconds(5)));
            List<PonteHub.Pedido> recebidos = h.aguardar(1, Duration.ofSeconds(2));
            assertEquals(1, recebidos.size());
            assertTrue(h.aguardar(2, Duration.ofMillis(20)).isEmpty(), "o cluster 2 não recebe pedido do 1");
            assertFalse(h.responder(2, p.id(), new PonteHub.Resposta(true, 200, "x", null)), "cluster 2 não responde pelo 1");
            assertTrue(h.responder(1, p.id(), new PonteHub.Resposta(true, 200, Map.of("a", 1), null)));
            assertTrue(f.get(2, TimeUnit.SECONDS).ok());
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    void limiteDeTaxaPorCluster() {
        PonteHub h = hub();
        h.visto(1, null);
        ExecutorService ex = Executors.newCachedThreadPool();
        try {
            for (int i = 0; i < PonteHub.MAX_PEDIDOS_POR_MINUTO; i++) {
                // sem Ponte respondendo, cada chamada espera o tempo limite; usa limite curto
                try { h.chamar(1, pedido("get"), Duration.ofMillis(1)); } catch (BusinessException e) { assertEquals(504, e.status().value()); }
            }
            var e = assertThrows(BusinessException.class, () -> h.chamar(1, pedido("get"), Duration.ofMillis(1)));
            assertEquals(429, e.status().value());
            agora = agora.plusSeconds(61);
            h.visto(1, null);
            assertEquals(504, assertThrows(BusinessException.class, () -> h.chamar(1, pedido("get"), Duration.ofMillis(1))).status().value());
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    void desconectarDerrubaPendentesFilaEFotos() throws Exception {
        PonteHub h = hub();
        h.visto(1, null);
        h.guardarFoto(1, "pods", List.of(Map.of("nome", "a")));
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            Future<PonteHub.Resposta> f = ex.submit(() -> h.chamar(1, pedido("get"), Duration.ofSeconds(5)));
            Thread.sleep(100);
            Future<List<PonteHub.Pedido>> espera = ex.submit(() -> h.aguardar(1, Duration.ofSeconds(5)));
            h.desconectar(1);
            PonteHub.Resposta r = f.get(2, TimeUnit.SECONDS);
            assertFalse(r.ok());
            assertTrue(h.foto(1, "pods").isEmpty());
            assertFalse(h.estado(1).conectada());
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    void fotoGuardaNoMaximoOLimiteDeItens() {
        PonteHub h = hub();
        List<Map<String, Object>> muitos = new ArrayList<>();
        for (int i = 0; i < PonteHub.MAX_ITENS + 50; i++) muitos.add(Map.of("nome", "p" + i));
        h.guardarFoto(1, "pods", muitos);
        assertEquals(PonteHub.MAX_ITENS, h.foto(1, "pods").orElseThrow().itens().size());
    }
}
