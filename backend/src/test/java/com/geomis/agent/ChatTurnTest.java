package com.geomis.agent;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.StringReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Turno de resposta do painel (REGRAS.md 11.5): armazenamento, stream SSE, reconexão e tempo limite. */
class ChatTurnTest {
    static final class Relogio extends Clock {
        Instant agora = Instant.parse("2026-01-01T10:00:00Z");
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return agora; }
        void avanca(Duration d) { agora = agora.plus(d); }
    }

    static final String A = "web:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    static final String B = "web:bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";

    /** Lê o SSE já escrito: lista de "tipo|id|data". */
    static List<String> eventos(String sse) {
        List<String> out = new ArrayList<>();
        for (String bloco : sse.split("\n\n")) {
            String type = null, id = null, data = null;
            for (String l : bloco.split("\n")) {
                if (l.startsWith("event: ")) type = l.substring(7);
                else if (l.startsWith("id: ")) id = l.substring(4);
                else if (l.startsWith("data: ")) data = l.substring(6);
            }
            if (type != null) out.add(type + "|" + id + "|" + data);
        }
        return out;
    }

    static String textoDosDeltas(String sse) {
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("event: delta\\ndata: \\{\"seq\":\\d+,\"type\":\"delta\",\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(sse);
        while (m.find()) sb.append(m.group(1));
        return sb.toString();
    }

    static String bombear(ChatTurnStore s, String conv, long after) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TurnStreamer.pump(s, conv, after, out, Duration.ofMillis(50), Duration.ofSeconds(5), () -> false, "dono@x.com");
        return out.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void textoParcialChegaAntesDoFimDoTurno() throws Exception {
        ChatTurnStore s = new ChatTurnStore();
        s.begin(A, "dono@x.com");
        s.delta(A, "Olá, ");
        s.step(A, "t1", "ler documento", "start");

        // o turno ainda roda: o cliente recebe o parcial e o stream fica aberto (keep-alive)
        PipedOutputStream pout = new PipedOutputStream();
        PipedInputStream pin = new PipedInputStream(pout, 1 << 16);
        CountDownLatch fim = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try { TurnStreamer.pump(s, A, 0, pout, Duration.ofMillis(30), Duration.ofSeconds(5), () -> false, "dono@x.com"); }
            catch (Exception ignored) { }
            fim.countDown();
        });
        t.start();
        StringBuilder lido = new StringBuilder();
        long limite = System.currentTimeMillis() + 3000;
        while (!lido.toString().contains(": ping") && System.currentTimeMillis() < limite) {
            if (pin.available() > 0) lido.append(new String(pin.readNBytes(pin.available())));
            else Thread.sleep(10);
        }
        assertTrue(lido.toString().contains("\"text\":\"Olá, \""), "texto parcial já chegou");
        assertTrue(lido.toString().contains("event: step"), "etapa já chegou");
        assertTrue(lido.toString().contains(": ping"), "keep-alive enquanto nada acontece");
        assertFalse(lido.toString().contains("event: done"), "o turno ainda não terminou");
        assertEquals(1, fim.getCount(), "stream aberto");

        s.delta(A, "mundo");
        s.finish(A, ChatTurnStore.Status.DONE, "Olá, mundo");
        assertTrue(fim.await(3, TimeUnit.SECONDS), "o stream fecha depois do evento final");
        lido.append(new String(pin.readNBytes(pin.available())));
        assertTrue(lido.toString().contains("event: done"));
    }

    @Test
    void quedaDeConexaoNoMeioReconectaSemDuplicarNemPular() throws Exception {
        ChatTurnStore s = new ChatTurnStore();
        s.begin(A, "dono@x.com");
        s.delta(A, "um ");
        s.delta(A, "dois ");

        // 1ª conexão: lê o já gerado e cai (o cliente some)
        AtomicBoolean caiu = new AtomicBoolean();
        ByteArrayOutputStream out1 = new ByteArrayOutputStream();
        Thread t = new Thread(() -> {
            try { TurnStreamer.pump(s, A, 0, out1, Duration.ofMillis(20), Duration.ofSeconds(5), caiu::get, "dono@x.com"); }
            catch (Exception ignored) { }
        });
        t.start();
        Thread.sleep(150);
        caiu.set(true);
        t.join(2000);
        String primeira = out1.toString();
        assertEquals("um dois ", textoDosDeltas(primeira));
        assertFalse(s.find(A).orElseThrow().status() != ChatTurnStore.Status.RUNNING, "a geração não depende do cliente");

        // com o cliente fora, o turno anda
        s.delta(A, "três ");
        s.step(A, "t1", "criar tarefa", "start");
        s.step(A, "t1", "criar tarefa", "ok");
        s.delta(A, "fim");
        s.finish(A, ChatTurnStore.Status.DONE, "um dois três fim");

        // reconecta de onde parou (último id recebido = 2)
        long ultimo = 2;
        String segunda = bombear(s, A, ultimo);
        assertEquals("três fim", textoDosDeltas(segunda), "só a continuação, sem repetir 'um dois'");
        List<String> ev = eventos(segunda);
        assertEquals("delta|3|", ev.get(0).substring(0, 8));
        assertTrue(ev.get(ev.size() - 1).startsWith("done|7|"));
        // todos os ids em ordem, sem buraco
        long esperado = ultimo + 1;
        for (String e : ev) assertEquals(String.valueOf(esperado++), e.split("\\|", 3)[1]);
    }

    @Test
    void reconectarDepoisDoFimMostraARespostaFinalSemRecarregar() throws Exception {
        ChatTurnStore s = new ChatTurnStore();
        s.begin(A, "dono@x.com");
        s.delta(A, "oi");
        s.finish(A, ChatTurnStore.Status.DONE, "oi");
        String sse = bombear(s, A, 0);
        List<String> ev = eventos(sse);
        assertEquals(2, ev.size());
        assertTrue(ev.get(1).startsWith("done|2|"));
        assertTrue(ev.get(1).contains("\"text\":\"oi\"") && ev.get(1).contains("\"state\":\"done\""));
        // sem turno nenhum (nunca rodou ou expirou): idle, e o painel recarrega as mensagens do banco
        assertEquals("idle", eventos(bombear(s, B, 0)).get(0).split("\\|")[0]);
    }

    @Test
    void trocaDeConversaEDuasEmParaleloNaoSeMisturamNemSeCancelam() throws Exception {
        ChatTurnStore s = new ChatTurnStore();
        s.begin(A, "dono@x.com");
        s.begin(B, "dono@x.com");
        s.delta(A, "resposta de A");
        s.delta(B, "resposta de B");
        // o dono "troca de conversa": nenhum cliente em A; B termina primeiro
        s.finish(B, ChatTurnStore.Status.DONE, "resposta de B");
        assertTrue(s.running(A), "A continua rodando");
        assertFalse(s.running(B));
        s.delta(A, " completa");
        s.finish(A, ChatTurnStore.Status.DONE, "resposta de A completa");

        String a = bombear(s, A, 0);
        String b = bombear(s, B, 0);
        assertEquals("resposta de A completa", textoDosDeltas(a));
        assertEquals("resposta de B", textoDosDeltas(b));
        assertFalse(a.contains("resposta de B"));
        assertFalse(b.contains("resposta de A"));
    }

    @Test
    void umaRespostaPorVezEmCadaConversa() {
        ChatTurnStore s = new ChatTurnStore();
        s.begin(A, "dono@x.com");
        assertThrows(ChatTurnStore.EmAndamento.class, () -> s.begin(A, "dono@x.com"));
        s.begin(B, "dono@x.com"); // outra conversa não é afetada
        s.finish(A, ChatTurnStore.Status.DONE, "ok");
        s.begin(A, "dono@x.com"); // terminou: pode mandar outra
        assertTrue(s.running(A));
    }

    @Test
    void naoLidaSoParaQuemMandouEQuandoNinguemEstavaOlhando() {
        ChatTurnStore s = new ChatTurnStore();
        ChatTurnStore.Turn t = s.begin(A, "dono@x.com");
        s.delta(A, "x");
        assertTrue(s.running(A));
        s.finish(A, ChatTurnStore.Status.DONE, "x");
        assertTrue(s.unread(A, "dono@x.com"));
        assertFalse(s.unread(A, "outro@x.com"));
        s.markSeen(A, "dono@x.com");
        assertFalse(s.unread(A, "dono@x.com"));

        s.begin(B, "dono@x.com");
        ChatTurnStore.Turn tb = s.find(B).orElseThrow();
        s.viewing(tb, true); // aba conectada quando termina: já foi vista
        s.finish(B, ChatTurnStore.Status.DONE, "y");
        assertFalse(s.unread(B, "dono@x.com"));
        assertNotNull(t);
    }

    @Test
    void semNenhumEventoPassaOTempoLimiteEEncerraComAviso() {
        Relogio r = new Relogio();
        ChatTurnStore s = new ChatTurnStore(r);
        AgentClient agent = mock(AgentClient.class);
        ConversationService conv = mock(ConversationService.class);
        ChatTurnService svc = new ChatTurnService(s, agent, conv, Duration.ofMinutes(5), Runnable::run);
        s.begin(A, "dono@x.com");
        s.delta(A, "começou");

        r.avanca(Duration.ofMinutes(4));
        svc.vigiar();
        assertTrue(s.running(A), "ainda dentro do limite");

        s.step(A, "t1", "ferramenta", "start"); // um evento renova o prazo
        r.avanca(Duration.ofMinutes(4));
        svc.vigiar();
        assertTrue(s.running(A));

        r.avanca(Duration.ofMinutes(2));
        svc.vigiar();
        ChatTurnStore.Turn t = s.find(A).orElseThrow();
        assertEquals(ChatTurnStore.Status.TIMEOUT, t.status());
        List<ChatTurnStore.Event> ev = t.after(0);
        ChatTurnStore.Event ultimo = ev.get(ev.size() - 1);
        assertEquals("done", ultimo.type());
        assertEquals("timeout", ultimo.state());
        assertEquals("⚠️ O agente não respondeu a tempo.", ultimo.text());
        verify(agent).abortar("dono@x.com", A);
        verify(conv).append(A, "assistant", "⚠️ O agente não respondeu a tempo.", null, null);
    }

    @Test
    void respostaAtrasadaDepoisDoTempoLimiteNaoSobrescreveNada() {
        Relogio r = new Relogio();
        ChatTurnStore s = new ChatTurnStore(r);
        AgentClient agent = mock(AgentClient.class);
        ConversationService conv = mock(ConversationService.class);
        ChatTurnService svc = new ChatTurnService(s, agent, conv, Duration.ofMinutes(1), Runnable::run);
        s.begin(A, "dono@x.com");
        r.avanca(Duration.ofMinutes(2));
        svc.vigiar();
        when(agent.chat(anyString(), anyString(), any(), anyString(), any(), any())).thenReturn("resposta tardia");
        svc.run("dono@x.com", A, "oi", "", "web", List.of());
        assertEquals(ChatTurnStore.Status.TIMEOUT, s.find(A).orElseThrow().status());
        verify(conv, never()).guardarEtapas(anyString(), anyString());
    }

    @Test
    void geracaoRodaEmSegundoPlanoEGuardaEtapasDoComecoAoFim() throws Exception {
        ChatTurnStore s = new ChatTurnStore();
        AgentClient agent = mock(AgentClient.class);
        ConversationService conv = mock(ConversationService.class);
        CountDownLatch solta = new CountDownLatch(1);
        when(agent.chat(eq(A), anyString(), any(), anyString(), any(), any())).thenAnswer(inv -> {
            AgentClient.Events ev = inv.getArgument(5);
            ev.delta("Vou ler o documento. ");
            ev.step("t1", "documentos ler gac/x", "start");
            solta.await(3, TimeUnit.SECONDS); // segura no meio: o turno está em andamento sem nenhum cliente
            ev.step("t1", "documentos ler gac/x", "ok");
            ev.delta("Pronto.");
            return "Pronto.";
        });
        Executor outraThread = r -> new Thread(r).start();
        ChatTurnService svc = new ChatTurnService(s, agent, conv, Duration.ofMinutes(5), outraThread);

        svc.start("dono@x.com", A, "leia", "", "web", List.of());
        long limite = System.currentTimeMillis() + 3000;
        while (s.find(A).orElseThrow().lastSeq() < 2 && System.currentTimeMillis() < limite) Thread.sleep(10);
        assertTrue(s.running(A), "em andamento, com texto e etapa já guardados");
        assertEquals(2, s.find(A).orElseThrow().after(0).size());

        solta.countDown();
        limite = System.currentTimeMillis() + 3000;
        while (s.running(A) && System.currentTimeMillis() < limite) Thread.sleep(10);
        ChatTurnStore.Turn t = s.find(A).orElseThrow();
        assertEquals(ChatTurnStore.Status.DONE, t.status());
        // o texto final não entra nas etapas; a ferramenta e o texto entre elas, sim (uma linha por ferramenta, atualizada)
        verify(conv).guardarEtapas(eq(A), argThat(j -> j.contains("documentos ler gac/x") && j.contains("\"s\":\"ok\"")
                && j.contains("Vou ler o documento.") && !j.contains("\"t\":\"Pronto.\"")));
    }

    @Test
    void erroDoAgenteViraAvisoNaConversaEFimDoTurno() {
        ChatTurnStore s = new ChatTurnStore();
        AgentClient agent = mock(AgentClient.class);
        ConversationService conv = mock(ConversationService.class);
        when(agent.chat(anyString(), anyString(), any(), anyString(), any(), any())).thenReturn("⚠️ Limite de requisições atingido.");
        ChatTurnService svc = new ChatTurnService(s, agent, conv, Duration.ofMinutes(5), Runnable::run);
        svc.start("dono@x.com", A, "oi", "", "web", List.of());
        assertEquals(ChatTurnStore.Status.ERROR, s.find(A).orElseThrow().status());
        verify(conv).append(A, "assistant", "⚠️ Limite de requisições atingido.", null, null);

        when(agent.chat(anyString(), anyString(), any(), anyString(), any(), any())).thenThrow(new IllegalStateException("boom"));
        svc.start("dono@x.com", B, "oi", "", "web", List.of());
        assertEquals(ChatTurnStore.Status.ERROR, s.find(B).orElseThrow().status()); // nunca fica "digitando" para sempre
    }

    @Test
    void respostaEmBrancoViraAvisoGravadoEFimDoTurno() {
        ChatTurnStore s = new ChatTurnStore();
        AgentClient agent = mock(AgentClient.class);
        ConversationService conv = mock(ConversationService.class);
        when(agent.chat(anyString(), anyString(), any(), anyString(), any(), any())).thenReturn("  ");
        ChatTurnService svc = new ChatTurnService(s, agent, conv, Duration.ofMinutes(5), Runnable::run);
        svc.start("dono@x.com", A, "oi", "", "web", List.of());
        assertEquals(ChatTurnStore.Status.ERROR, s.find(A).orElseThrow().status());
        verify(conv).append(A, "assistant", ChatTurnService.FALHA, null, null);
    }

    @Test
    void leOStreamDoAgenteLinhaALinhaEIgnoraKeepAliveELixo() throws Exception {
        List<String> got = new ArrayList<>();
        AgentClient.Events ev = new AgentClient.Events() {
            @Override public void delta(String t) { got.add("d:" + t); }
            @Override public void step(String id, String label, String state) { got.add("s:" + id + ":" + state); }
        };
        String nd = "{\"t\":\"ping\"}\n{\"t\":\"delta\",\"text\":\"Olá \"}\nlixo que não é json\n"
                + "{\"t\":\"step\",\"id\":\"c1\",\"label\":\"x\",\"state\":\"start\"}\n{\"t\":\"delta\",\"text\":\"mundo\"}\n"
                + "{\"t\":\"result\",\"reply\":\"Olá mundo\",\"provider\":\"gemini\",\"model\":\"m\"}\n";
        AgentClient.ChatResponse r = AgentClient.lerStream(new java.io.BufferedReader(new StringReader(nd)), ev);
        assertEquals(List.of("d:Olá ", "s:c1:start", "d:mundo"), got);
        assertEquals("Olá mundo", r.reply());
        assertEquals("gemini", r.provider());
        assertFalse(r.failed());
        // conexão que acaba sem o result (agente caiu): null, e o AgentClient trata como "sem resposta"
        assertNull(AgentClient.lerStream(new java.io.BufferedReader(new StringReader("{\"t\":\"ping\"}\n")), ev));
    }
}
