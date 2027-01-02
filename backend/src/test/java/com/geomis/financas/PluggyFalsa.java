package com.geomis.financas;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayDeque;
import java.util.Deque;

/** Pluggy simulada: responde por trecho do caminho, sem rede. Respostas em fila (a última se repete). */
class PluggyFalsa implements PluggyClient.Transporte {
    final List<String> chamadas = new ArrayList<>();
    final List<Long> esperas = new ArrayList<>();
    final Map<String, Deque<PluggyClient.Resposta>> rotas = new LinkedHashMap<>();
    int logins;
    Instant agora = Instant.parse("2027-01-02T12:00:00Z");

    final Clock relogio = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return Clock.fixed(agora, z); }
        @Override public Instant instant() { return agora; }
    };

    PluggyClient cliente() {
        return new PluggyClient(this, esperas::add, relogio);
    }

    static PluggyClient.Resposta ok(String corpo) {
        return new PluggyClient.Resposta(200, corpo, null);
    }

    static String lista(String... itens) {
        return "{\"page\":1,\"totalPages\":1,\"results\":[" + String.join(",", itens) + "]}";
    }

    /** A rota mais específica (trecho mais longo) ganha. */
    void responder(String trecho, PluggyClient.Resposta... respostas) {
        rotas.put(trecho, new ArrayDeque<>(List.of(respostas)));
    }

    @Override
    public PluggyClient.Resposta enviar(String metodo, String caminho, Map<String, String> cabecalhos, String corpo) {
        chamadas.add(metodo + " " + caminho);
        var rota = rotas.keySet().stream().filter(caminho::contains).max((a, b) -> a.length() - b.length());
        if (rota.isPresent()) {
            var fila = rotas.get(rota.get());
            return fila.size() > 1 ? fila.poll() : fila.peek();
        }
        if (caminho.equals("/auth")) return ok("{\"apiKey\":\"chave-" + (++logins) + "\"}");
        return ok(lista());
    }
}
