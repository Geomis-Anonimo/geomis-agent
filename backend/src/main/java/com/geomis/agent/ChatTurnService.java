package com.geomis.agent;

import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Roda a resposta do agente no painel em segundo plano (REGRAS.md 11.5): quem pede só dispara o turno e depois acompanha
 * pelo stream/polling. A geração é do backend; fechar a aba, perder a conexão ou trocar de conversa não a afeta.
 * Cada conversa roda no próprio turno (em paralelo com as outras). Sem nenhum evento (texto ou etapa) por
 * {@code idle}, o turno é encerrado com o aviso "O agente não respondeu a tempo".
 */
@Service
public class ChatTurnService {
    private static final Logger log = LoggerFactory.getLogger(ChatTurnService.class);
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    public static final String SEM_RESPOSTA = AgentClient.ABORTADA;
    static final String FALHA = "⚠️ Não consegui concluir a resposta agora. Tente de novo.";
    static final String OCUPADO = "⚠️ O servidor está respondendo muitas conversas agora. Tente de novo em instantes.";

    private final ChatTurnStore turns;
    private final AgentClient agent;
    private final ConversationService conversations;
    private final Duration idle;
    private final Executor executor;

    @Autowired
    public ChatTurnService(ChatTurnStore turns, AgentClient agent, ConversationService conversations,
                           @Value("${geomis.chat-idle-timeout:5m}") Duration idle) {
        this(turns, agent, conversations, idle, pool());
    }

    ChatTurnService(ChatTurnStore turns, AgentClient agent, ConversationService conversations, Duration idle, Executor executor) {
        this.turns = turns;
        this.agent = agent;
        this.conversations = conversations;
        this.idle = idle;
        this.executor = executor;
    }

    private static Executor pool() {
        AtomicInteger n = new AtomicInteger();
        ThreadPoolExecutor ex = new ThreadPoolExecutor(8, 32, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), r -> {
            Thread t = new Thread(r, "chat-turn-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        ex.allowCoreThreadTimeOut(true);
        return ex;
    }

    /** Abre o turno e dispara a resposta. Erro (ChatTurnStore.EmAndamento) se a conversa já está respondendo. */
    public void start(String actor, String conversationId, String text, String context, String channel,
                      List<ImageService.Loaded> images) {
        turns.begin(conversationId, actor);
        try {
            executor.execute(() -> run(actor, conversationId, text, context, channel, images));
        } catch (RejectedExecutionException e) {
            turns.finish(conversationId, ChatTurnStore.Status.ERROR, OCUPADO);
        }
    }

    void run(String actor, String conv, String text, String context, String channel, List<ImageService.Loaded> images) {
        Atual.como(actor, () -> {
            AgentClient.Events ev = new AgentClient.Events() {
                @Override public void delta(String t) { turns.delta(conv, t); }
                @Override public void step(String id, String label, String state) { turns.step(conv, id, label, state); }
            };
            String reply;
            try {
                reply = agent.chat(conv, text, context, channel, images, ev);
            } catch (RuntimeException e) {
                log.error("Falha ao responder no painel: {}", e.getClass().getSimpleName());
                reply = FALHA;
            }
            if (reply == null || reply.isBlank()) reply = FALHA;
            ChatTurnStore.Turn turn = turns.find(conv).orElse(null);
            if (turn == null || !turn.running()) return; // o tempo limite já encerrou este turno: a resposta atrasada não vale mais
            ChatTurnStore.Status st = reply.startsWith("⚠️") ? ChatTurnStore.Status.ERROR
                    : AgentClient.INTERROMPIDA.equals(reply) ? ChatTurnStore.Status.STOPPED : ChatTurnStore.Status.DONE;
            try {
                if (st == ChatTurnStore.Status.DONE) {
                    String etapas = etapasJson(turn.timelineWithout(reply));
                    if (etapas != null) conversations.guardarEtapas(conv, etapas);
                } else if (st == ChatTurnStore.Status.ERROR) {
                    conversations.append(conv, "assistant", reply, null, null); // o aviso fica na conversa depois de recarregar
                }
            } catch (RuntimeException e) {
                log.warn("Não consegui guardar a resposta do turno: {}", e.getClass().getSimpleName());
            }
            turns.finish(conv, st, reply);
        });
    }

    /** Etapas para guardar com a resposta (null se não houve ferramenta). */
    static String etapasJson(List<ChatTurnStore.Item> items) {
        if (items.stream().noneMatch(i -> "step".equals(i.kind()))) return null;
        List<Map<String, String>> out = items.stream().map(i -> {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("k", i.kind());
            m.put("t", i.text());
            if (i.id() != null) m.put("id", i.id());
            if (i.state() != null) m.put("s", i.state());
            return m;
        }).toList();
        return JSON.writeValueAsString(out);
    }

    /** Vigia: turno sem nenhum evento há mais que o limite é encerrado, com aviso, para nunca ficar "digitando" para sempre. */
    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    public void vigiar() {
        for (ChatTurnStore.Turn t : turns.idle(idle)) {
            String conv = t.conversationId;
            if (!turns.finish(conv, ChatTurnStore.Status.TIMEOUT, SEM_RESPOSTA)) continue;
            log.warn("Turno sem eventos há mais de {} min: encerrado", idle.toMinutes());
            try {
                Atual.como(t.owner(), () -> {
                    agent.abortar(t.owner(), conv);
                    conversations.append(conv, "assistant", SEM_RESPOSTA, null, null);
                });
            } catch (RuntimeException e) {
                log.warn("Não consegui encerrar o turno parado: {}", e.getClass().getSimpleName());
            }
        }
    }
}
