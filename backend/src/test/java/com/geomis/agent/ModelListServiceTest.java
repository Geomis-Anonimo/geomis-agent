package com.geomis.agent;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ModelListServiceTest {

    static class Relogio extends Clock {
        long agora = 1_000_000;
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(agora); }
        public long millis() { return agora; }
    }

    static ModelListService.Raw raw(String... ids) {
        return new ModelListService.Raw(java.util.Arrays.stream(ids).map(i -> new ModelListService.RawModel(i, null)).toList(), true);
    }

    @Test
    void filtraSoChatEGuardaEmCache() {
        AtomicInteger chamadas = new AtomicInteger();
        var rel = new Relogio();
        var svc = new ModelListService((p, a, k) -> {
            chamadas.incrementAndGet();
            return raw("gpt-4o", "text-embedding-3-small", "o3", "whisper-1", "gpt-4o-2024-08-06", "gpt-5");
        }, rel);

        var src = svc.list("openai", "owner", null, "a@x.com");
        assertTrue(src.dynamic());
        assertEquals(List.of("gpt-5", "gpt-4o", "o3"), src.models().stream().map(ModelCatalog.Listed::id).toList());
        svc.list("openai", "owner", null, "b@x.com");
        assertEquals(1, chamadas.get(), "chave do servidor: cache compartilhado");

        rel.agora += ModelListService.TTL.toMillis() + 1;
        svc.list("openai", "owner", null, "a@x.com");
        assertEquals(2, chamadas.get(), "cache expirou");
    }

    @Test
    void chaveDoUsuarioNaoVaiParaOutroUsuario() {
        AtomicInteger chamadas = new AtomicInteger();
        var svc = new ModelListService((p, a, k) -> { chamadas.incrementAndGet(); return raw("gpt-4o"); }, new Relogio());
        svc.list("openai", "apikey", "sk-a", "a@x.com");
        svc.list("openai", "apikey", "sk-b", "b@x.com");
        svc.list("openai", "apikey", "sk-a", "a@x.com");
        assertEquals(2, chamadas.get());
    }

    @Test
    void falhaOuIndisponivelUsaListaFixa() {
        var svc = new ModelListService((p, a, k) -> { throw new IllegalStateException("fora do ar"); }, new Relogio());
        var src = svc.list("claude", "owner", null, "a@x.com");
        assertFalse(src.dynamic());
        assertFalse(src.models().isEmpty());
        assertTrue(src.models().stream().anyMatch(m -> m.id().equals("claude-opus-5-5")));

        // assinatura do Claude (sem chave de API): o agente diz "indisponível" e vale a lista fixa
        var assin = new ModelListService((p, a, k) -> new ModelListService.Raw(List.of(), false), new Relogio());
        assertFalse(assin.list("claude", "owner", null, "a@x.com").dynamic());
    }

    @Test
    void provedorSemListaRetornaVazio() {
        var svc = new ModelListService((p, a, k) -> raw("x"), new Relogio());
        assertTrue(svc.list("compat", "apikey", "k", "a@x.com").models().isEmpty());
    }
}
