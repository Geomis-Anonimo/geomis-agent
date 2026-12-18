package com.geomis.agent;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turno de resposta do agente no painel (REGRAS.md 11.5). Cada conversa tem o seu: a geração roda no backend,
 * não depende de nenhuma aba conectada, e tudo que o agente produz (texto aos pedaços e etapas de ferramenta)
 * fica aqui, numerado. Quem conecta (stream SSE ou polling) pede "o que veio depois do evento N": ao reconectar
 * recebe o já gerado e a continuação, sem duplicar nem pular. Só em memória; depois de terminar, o turno fica 1 h
 * (a resposta final já está no Postgres).
 */
@Component
public class ChatTurnStore {
    public static final Duration RETENTION = Duration.ofHours(1);
    /** Eventos guardados por turno. Passou disso, só o evento final (com a resposta completa) é garantido. */
    static final int MAX_EVENTS = 20_000;
    static final int MAX_TIMELINE = 2_000;
    static final int MAX_TIMELINE_TEXT = 200_000;

    public enum Status { RUNNING, DONE, ERROR, STOPPED, TIMEOUT;
        public String wire() { return name().toLowerCase(java.util.Locale.ROOT); } }

    /** type: delta (text) | step (id, text = rótulo, state = start|ok|erro) | done (text = resposta final, state = status). */
    public record Event(long seq, String type, String text, String id, String state) {}

    /** Linha da linha do tempo guardada com a resposta: "text" ou "step". */
    public record Item(String kind, String text, String id, String state) {}

    /** Uma execução. Todo acesso ao estado é sincronizado na própria instância. */
    public static final class Turn {
        public final String conversationId;
        final String owner;
        final Instant startedAt;
        private Status status = Status.RUNNING;
        private final List<Event> events = new ArrayList<>();
        private final List<Item> timeline = new ArrayList<>();
        private int timelineText;
        private Instant lastEventAt;
        private Instant finishedAt;
        private boolean unread;
        private int viewers;
        private Instant lastViewedAt = Instant.EPOCH;

        Turn(String conversationId, String owner, Instant now) {
            this.conversationId = conversationId;
            this.owner = owner;
            this.startedAt = now;
            this.lastEventAt = now;
        }

        public String owner() { return owner; }
        public synchronized Status status() { return status; }
        public synchronized boolean running() { return status == Status.RUNNING; }
        public synchronized long lastSeq() { return events.size(); }
        public synchronized Instant lastEventAt() { return lastEventAt; }
        public synchronized boolean unread() { return unread; }

        /** Eventos com seq > after (cópia). */
        public synchronized List<Event> after(long after) {
            int from = (int) Math.max(0, Math.min(after, events.size()));
            return new ArrayList<>(events.subList(from, events.size()));
        }

        /** Espera por eventos novos (ou o fim do turno) até max; devolve o que veio depois de `after` (pode ser vazio). */
        public synchronized List<Event> await(long after, Duration max) throws InterruptedException {
            long deadline = System.nanoTime() + max.toNanos();
            while (events.size() <= after && status == Status.RUNNING) {
                long left = deadline - System.nanoTime();
                if (left <= 0) break;
                java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            return after(after);
        }

        /** Linha do tempo (textos e etapas) para guardar junto da resposta; o texto final fica de fora (é a própria resposta). */
        public synchronized List<Item> timelineWithout(String finalReply) {
            List<Item> out = new ArrayList<>(timeline);
            if (finalReply != null && !out.isEmpty()) {
                Item last = out.get(out.size() - 1);
                if ("text".equals(last.kind()) && finalReply.strip().endsWith(last.text().strip())) out.remove(out.size() - 1);
            }
            out.removeIf(i -> "text".equals(i.kind()) && i.text().isBlank());
            return out;
        }
    }

    private final Map<String, Turn> turns = new ConcurrentHashMap<>();
    private final Clock clock;

    public ChatTurnStore() { this(Clock.systemUTC()); }

    ChatTurnStore(Clock clock) { this.clock = clock; }

    /** Já existe resposta em andamento nesta conversa. */
    public static class EmAndamento extends RuntimeException {
        public EmAndamento() { super("Esta conversa ainda está respondendo. Espere terminar ou clique em Parar."); }
    }

    /** Abre o turno da conversa. Erro se ela já está respondendo (uma resposta por vez em cada conversa). */
    public Turn begin(String conversationId, String owner) {
        purge();
        Turn novo = new Turn(conversationId, owner, clock.instant());
        Turn[] ficou = new Turn[1];
        turns.compute(conversationId, (k, atual) -> {
            if (atual != null && atual.running()) { ficou[0] = atual; return atual; }
            return novo;
        });
        if (ficou[0] != null) throw new EmAndamento();
        return novo;
    }

    public Optional<Turn> find(String conversationId) {
        return Optional.ofNullable(turns.get(conversationId));
    }

    public boolean running(String conversationId) {
        Turn t = turns.get(conversationId);
        return t != null && t.running();
    }

    /** Resposta nova que o dono ainda não viu (só para quem mandou a mensagem). */
    public boolean unread(String conversationId, String me) {
        Turn t = turns.get(conversationId);
        return t != null && me != null && me.equals(t.owner) && t.unread();
    }

    public void delta(String conversationId, String text) {
        if (text == null || text.isEmpty()) return;
        Turn t = turns.get(conversationId);
        if (t == null) return;
        synchronized (t) {
            if (t.status != Status.RUNNING) return;
            if (t.timelineText < MAX_TIMELINE_TEXT) {
                Item last = t.timeline.isEmpty() ? null : t.timeline.get(t.timeline.size() - 1);
                if (last != null && "text".equals(last.kind())) t.timeline.set(t.timeline.size() - 1, new Item("text", last.text() + text, null, null));
                else if (t.timeline.size() < MAX_TIMELINE) t.timeline.add(new Item("text", text, null, null));
                t.timelineText += text.length();
            }
            add(t, "delta", text, null, null);
        }
    }

    public void step(String conversationId, String id, String label, String state) {
        Turn t = turns.get(conversationId);
        if (t == null || id == null) return;
        synchronized (t) {
            if (t.status != Status.RUNNING) return;
            String lbl = label == null ? "" : label.substring(0, Math.min(label.length(), 200));
            boolean found = false;
            for (int i = t.timeline.size() - 1; i >= 0 && !found; i--) {
                Item it = t.timeline.get(i);
                if ("step".equals(it.kind()) && id.equals(it.id())) { t.timeline.set(i, new Item("step", lbl, id, state)); found = true; }
            }
            if (!found && t.timeline.size() < MAX_TIMELINE) t.timeline.add(new Item("step", lbl, id, state));
            add(t, "step", lbl, id, state);
        }
    }

    /** Encerra o turno (a primeira chamada vence; as seguintes devolvem false). A resposta final vai no último evento. */
    public boolean finish(String conversationId, Status status, String reply) {
        Turn t = turns.get(conversationId);
        if (t == null) return false;
        synchronized (t) {
            if (t.status != Status.RUNNING) return false;
            t.status = status;
            t.finishedAt = clock.instant();
            // O evento final entra mesmo acima do limite: quem reconecta sempre recebe a resposta completa
            t.events.add(new Event(t.events.size() + 1, "done", reply, null, status.wire()));
            t.lastEventAt = t.finishedAt;
            t.unread = t.viewers == 0 && Duration.between(t.lastViewedAt, t.finishedAt).compareTo(Duration.ofSeconds(10)) > 0;
            t.notifyAll();
            return true;
        }
    }

    /** Alguém está olhando (stream aberto ou polling): a resposta que terminar agora não fica como "não lida". */
    public void viewing(Turn t, boolean on) {
        synchronized (t) {
            t.viewers += on ? 1 : -1;
            if (t.viewers < 0) t.viewers = 0;
            t.lastViewedAt = clock.instant();
        }
    }

    /** O dono abriu a conversa / recebeu a resposta. */
    public void markSeen(String conversationId, String me) {
        Turn t = turns.get(conversationId);
        if (t == null || me == null) return;
        synchronized (t) { if (me.equals(t.owner)) t.unread = false; }
        // quem só consultou o estado (polling) também conta como "viu" para um fim que acontecer logo depois
        synchronized (t) { t.lastViewedAt = clock.instant(); }
    }

    /** Turnos em andamento sem nenhum evento há mais que `idle` (vigia do tempo limite). */
    public List<Turn> idle(Duration idle) {
        Instant limit = clock.instant().minus(idle);
        List<Turn> out = new ArrayList<>();
        for (Turn t : turns.values()) {
            synchronized (t) { if (t.status == Status.RUNNING && t.lastEventAt.isBefore(limit)) out.add(t); }
        }
        return out;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    void purge() {
        Instant limit = clock.instant().minus(RETENTION);
        turns.values().removeIf(t -> { synchronized (t) { return t.finishedAt != null && t.finishedAt.isBefore(limit); } });
    }

    private void add(Turn t, String type, String text, String id, String state) {
        t.lastEventAt = clock.instant();
        if (t.events.size() < MAX_EVENTS) t.events.add(new Event(t.events.size() + 1, type, text, id, state));
        t.notifyAll();
    }
}
