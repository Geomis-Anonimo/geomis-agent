package com.geomis.agent;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Escreve o turno de uma conversa como SSE (REGRAS.md 11.5): primeiro o que já foi gerado depois do evento `after`,
 * depois o que vier ao vivo, com keep-alive (`: ping`) enquanto nada acontece. Cada evento leva `id: <seq>`; quem cair
 * reconecta com `after=<último seq recebido>` e não duplica nem perde trecho. O stream se fecha sozinho depois do evento
 * final ou do tempo máximo de uma conexão (`event: reconnect`), e o cliente reconecta.
 */
final class TurnStreamer {
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    private TurnStreamer() {}

    static Map<String, Object> json(ChatTurnStore.Event e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", e.seq());
        m.put("type", e.type());
        if (e.text() != null) m.put("text", e.text());
        if (e.id() != null) m.put("id", e.id());
        if (e.state() != null) m.put("state", e.state());
        return m;
    }

    static void pump(ChatTurnStore store, String conversationId, long after, OutputStream out, Duration heartbeat,
                     Duration maxConnection, BooleanSupplier clientGone, String viewer) throws IOException, InterruptedException {
        Optional<ChatTurnStore.Turn> found = store.find(conversationId);
        if (found.isEmpty()) {
            write(out, "event: idle\ndata: {}\n\n");
            return;
        }
        ChatTurnStore.Turn turn = found.get();
        store.viewing(turn, true);
        try {
            long cursor = after;
            long deadline = System.nanoTime() + maxConnection.toNanos();
            write(out, ": ok\n\n");
            while (!clientGone.getAsBoolean()) {
                List<ChatTurnStore.Event> batch = turn.await(cursor, heartbeat);
                if (batch.isEmpty()) {
                    if (!turn.running()) return;
                    if (System.nanoTime() > deadline) { write(out, "event: reconnect\ndata: {}\n\n"); return; }
                    write(out, ": ping\n\n");
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                for (ChatTurnStore.Event e : batch) {
                    sb.append("id: ").append(e.seq()).append("\nevent: ").append(e.type()).append("\ndata: ")
                      .append(JSON.writeValueAsString(json(e))).append("\n\n");
                    cursor = e.seq();
                }
                write(out, sb.toString());
                if ("done".equals(batch.get(batch.size() - 1).type())) {
                    store.markSeen(conversationId, viewer); // quem acompanhou até o fim já viu a resposta
                    return;
                }
                if (System.nanoTime() > deadline) { write(out, "event: reconnect\ndata: {}\n\n"); return; }
            }
        } finally {
            store.viewing(turn, false);
        }
    }

    private static void write(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
