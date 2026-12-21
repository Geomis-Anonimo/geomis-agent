package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Ponto de encontro entre o painel/chat e a Ponte (REGRAS.md 24). O Geomis nunca abre conexão com o cluster:
 * os pedidos de leitura ficam numa fila e a Ponte, que chama de dentro da rede dela, busca (long polling) e responde.
 * A Ponte também empurra fotos (snapshots) resumidas do cluster, guardadas aqui só na memória.
 * Estado em memória: um backend só (réplica única); ao reiniciar, a Ponte reconecta sozinha e manda tudo de novo.
 */
@Component
public class PonteHub {
    public static final Duration CONECTADA_ATE = Duration.ofSeconds(45);
    public static final int MAX_PEDIDOS_POR_MINUTO = 120;
    public static final int MAX_PENDENTES = 40;
    public static final int MAX_ITENS = 5000;
    public static final int MAX_BYTES_RESPOSTA = 2_000_000;

    public record Pedido(String id, String verbo, String tipo, String namespace, String nome, Map<String, Object> params) {
        /** Os parâmetros podem carregar valores (ex.: Secret): nunca aparecem em texto. */
        @Override public String toString() { return "Pedido[" + verbo + " " + tipo + " " + namespace + "/" + nome + "]"; }

        boolean aplicacao() { return "escrita".equals(tipo) && "aplicar".equals(verbo); }
    }

    public record Resposta(boolean ok, int status, Object dados, String erro) {
        public static Resposta erro(int status, String msg) { return new Resposta(false, status, null, msg); }
    }

    public record Estado(boolean conectada, Instant visto, Integer pingMs) {}

    public record Foto(List<Map<String, Object>> itens, Instant em) {}

    /** O que a Ponte achou de acesso a Secrets da service account além do liberado (só nomes de namespace). */
    public record AcessoSecrets(boolean global, List<String> namespaces) {}

    private static final class Canal {
        final BlockingQueue<Pedido> fila = new LinkedBlockingQueue<>();
        final ConcurrentHashMap<String, CompletableFuture<Resposta>> pendentes = new ConcurrentHashMap<>();
        /** Pedidos de aplicar ainda sem resposta: sobrevivem ao fechamento da janela. */
        final Set<String> aplicacoes = ConcurrentHashMap.newKeySet();
        volatile Boolean somenteLeitura;
        final ConcurrentHashMap<String, Foto> fotos = new ConcurrentHashMap<>();
        final Deque<Instant> recentes = new ArrayDeque<>();
        final AtomicLong versao = new AtomicLong();
        volatile Instant visto;
        volatile Integer ping;
        volatile long epoca;
        volatile AcessoSecrets acessoSecrets;
    }

    private final ConcurrentHashMap<Long, Canal> canais = new ConcurrentHashMap<>();
    private Supplier<Instant> relogio = Instant::now;

    void relogio(Supplier<Instant> r) { this.relogio = r; }

    private Canal canal(long id) { return canais.computeIfAbsent(id, k -> new Canal()); }

    // ---------- lado da Ponte ----------

    /** A Ponte apareceu (conectou ou pediu pedidos). Devolve true se estava offline até agora. */
    public boolean visto(long clusterId, Integer pingMs) {
        Canal c = canal(clusterId);
        boolean estavaOff = !conectada(c);
        c.visto = relogio.get();
        if (pingMs != null && pingMs >= 0 && pingMs < 600_000) c.ping = pingMs;
        if (estavaOff) c.versao.incrementAndGet();
        return estavaOff;
    }

    /** Espera até {@code max} por pedidos (long polling). Devolve vazio no tempo limite ou se o token foi revogado. */
    public List<Pedido> aguardar(long clusterId, Duration max) throws InterruptedException {
        Canal c = canal(clusterId);
        long epoca = c.epoca;
        long fim = System.nanoTime() + max.toNanos();
        List<Pedido> out = new ArrayList<>();
        while (out.isEmpty() && c.epoca == epoca) {
            long resta = fim - System.nanoTime();
            if (resta <= 0) break;
            Pedido p = c.fila.poll(Math.min(resta, 1_000_000_000L), TimeUnit.NANOSECONDS);
            if (p != null) {
                out.add(p);
                c.fila.drainTo(out, 9);
            }
        }
        if (c.epoca == epoca) c.visto = relogio.get();
        return out;
    }

    /** Resposta da Ponte. Só vale se o pedido é deste cluster (o id sozinho não basta). */
    public boolean responder(long clusterId, String pedidoId, Resposta r) {
        Canal c = canal(clusterId);
        CompletableFuture<Resposta> f = c.pendentes.remove(pedidoId);
        if (f == null) return false;
        f.complete(r);
        return true;
    }

    /** Foto resumida de um tipo de recurso, empurrada pela Ponte depois de uma mudança observada (watch). */
    public void guardarFoto(long clusterId, String tipo, List<Map<String, Object>> itens) {
        Canal c = canal(clusterId);
        List<Map<String, Object>> limpa = new ArrayList<>();
        for (Map<String, Object> m : itens) {
            if (limpa.size() >= MAX_ITENS) break;
            limpa.add(enxuto(m));
        }
        c.fotos.put(tipo, new Foto(Collections.unmodifiableList(limpa), relogio.get()));
        c.versao.incrementAndGet();
    }

    private static Map<String, Object> enxuto(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (out.size() >= 20) break;
            Object v = e.getValue();
            if (v instanceof String s) v = s.length() > 600 ? s.substring(0, 600) : s;
            else if (!(v == null || v instanceof Number || v instanceof Boolean)) v = String.valueOf(v);
            String k = e.getKey();
            if (k.length() <= 30) out.put(k, v);
        }
        return out;
    }

    public void acessoSecrets(long clusterId, AcessoSecrets a) {
        canal(clusterId).acessoSecrets = a;
    }

    public AcessoSecrets acessoSecrets(long clusterId) {
        Canal c = canais.get(clusterId);
        return c == null ? null : c.acessoSecrets;
    }

    // ---------- lado do Geomis (painel e chat) ----------

    public Estado estado(long clusterId) {
        Canal c = canais.get(clusterId);
        if (c == null) return new Estado(false, null, null);
        return new Estado(conectada(c), c.visto, c.ping);
    }

    private boolean conectada(Canal c) {
        Instant v = c.visto;
        return v != null && Duration.between(v, relogio.get()).compareTo(CONECTADA_ATE) < 0;
    }

    public Optional<Foto> foto(long clusterId, String tipo) {
        Canal c = canais.get(clusterId);
        return c == null ? Optional.empty() : Optional.ofNullable(c.fotos.get(tipo));
    }

    /** Muda a cada novidade (foto nova, Ponte conectou ou caiu): o painel só consulta isto para saber se precisa recarregar. */
    public long versao(long clusterId) {
        Canal c = canais.get(clusterId);
        if (c == null) return 0;
        if (c.visto != null && !conectada(c) && c.fotos.isEmpty() == false) {
            // Ponte sumiu: as fotos viram "sem dados ao vivo"
            c.fotos.clear();
            c.versao.incrementAndGet();
        }
        return c.versao.get();
    }

    /** Envia um pedido de leitura e espera a resposta. Falha rápido se a Ponte está offline. */
    public Resposta chamar(long clusterId, Pedido p, Duration limite) {
        boolean escrita = "escrita".equals(p.tipo()) && ("preparar".equals(p.verbo()) || "aplicar".equals(p.verbo()));
        if (!escrita && !LeituraPolicy.verboPermitido(p.verbo())) throw new BusinessException(HttpStatus.FORBIDDEN, "Só leitura: get, list e watch.");
        Canal c = canal(clusterId);
        if (!conectada(c)) throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "A Ponte deste cluster está offline.");
        Instant agora = relogio.get();
        synchronized (c.recentes) {
            while (!c.recentes.isEmpty() && Duration.between(c.recentes.peekFirst(), agora).compareTo(Duration.ofMinutes(1)) > 0) c.recentes.pollFirst();
            if (c.recentes.size() >= MAX_PEDIDOS_POR_MINUTO) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas leituras neste cluster. Espere um pouco.");
            c.recentes.addLast(agora);
        }
        if (c.pendentes.size() >= MAX_PENDENTES) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Há leituras demais em andamento neste cluster.");
        CompletableFuture<Resposta> f = new CompletableFuture<>();
        c.pendentes.put(p.id(), f);
        if (p.aplicacao()) c.aplicacoes.add(p.id());
        c.fila.add(p);
        try {
            return f.get(limite.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            c.fila.remove(p);
            throw new BusinessException(HttpStatus.GATEWAY_TIMEOUT, "A Ponte não respondeu a tempo.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "Leitura interrompida.");
        } catch (ExecutionException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "Falha ao ler o cluster.");
        } finally {
            c.fila.remove(p);
            c.aplicacoes.remove(p.id());
            c.pendentes.remove(p.id());
        }
    }

    /** true se o id é de uma aplicação em andamento neste cluster (a resposta vale mesmo fora da janela). */
    public boolean aplicacaoPendente(long clusterId, String pedidoId) {
        Canal c = canais.get(clusterId);
        return c != null && c.aplicacoes.contains(pedidoId);
    }

    /**
     * A janela fechou: descarta fila e fotos e responde o que estava pendente, menos as aplicações já entregues à Ponte
     * (o patch pode ter sido enviado; ele termina e a Ponte informa o resultado).
     */
    public void fecharJanela(long clusterId) {
        Canal c = canais.get(clusterId);
        if (c == null) return;
        c.epoca++;
        Set<String> naFila = new HashSet<>();
        for (Pedido p : c.fila) naFila.add(p.id());
        c.fila.clear();
        c.pendentes.forEach((id, f) -> {
            if (naFila.contains(id) || !c.aplicacoes.contains(id)) f.complete(Resposta.erro(503, "Ponte desconectada (fora da janela)."));
        });
        c.fotos.clear();
        c.visto = null;
        c.versao.incrementAndGet();
    }

    public void somenteLeitura(long clusterId, Boolean v) {
        canal(clusterId).somenteLeitura = v;
    }

    /** READ_ONLY informado pela Ponte; nulo = ainda não informou (Ponte antiga). */
    public Boolean somenteLeitura(long clusterId) {
        Canal c = canais.get(clusterId);
        return c == null ? null : c.somenteLeitura;
    }

    /** Token revogado/regenerado ou cluster removido: derruba a conexão, a fila e as fotos. */
    public void desconectar(long clusterId) {
        Canal c = canais.remove(clusterId);
        if (c == null) return;
        c.epoca++;
        c.fila.clear();
        c.pendentes.values().forEach(f -> f.complete(Resposta.erro(503, "Ponte desconectada.")));
        c.pendentes.clear();
        c.fotos.clear();
    }
}
