package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Canal de entrada da Ponte (REGRAS.md 24). A Ponte chama de dentro da rede do cluster, pelo mesmo domínio do painel
 * (BFF → backend), sempre com {@code X-Ponte-Token}. Não usa JWT de usuário nem o MCP: é um canal à parte, com token por cluster.
 * Long polling por HTTPS: funciona atrás de qualquer proxy. Token inválido/revogado e IP fora da lista: 401 igual, sem dizer o motivo.
 */
@RestController
@RequestMapping("/ponte")
public class PonteController {
    public static final String HEADER_TOKEN = "X-Ponte-Token";
    static final Duration ESPERA = Duration.ofSeconds(25);
    static final int FALHAS_POR_MINUTO = 20;

    private final ClusterService service;
    private final PonteHub hub;
    private final EscritaService escrita;
    private final Map<String, Deque<Instant>> falhas = new ConcurrentHashMap<>();

    public PonteController(ClusterService service, PonteHub hub, EscritaService escrita) {
        this.escrita = escrita;
        this.service = service;
        this.hub = hub;
    }

    private Cluster autenticar(String token, String ip) {
        Cluster c = autenticarToken(token, ip);
        // Janela de conexão: a regra que manda. Fora dela a Ponte é recusada (423), mesmo com token válido.
        service.exigirJanela(c);
        return c;
    }

    private Cluster autenticarToken(String token, String ip) {
        String chave = ip == null ? "?" : ip;
        Deque<Instant> f = falhas.computeIfAbsent(chave, k -> new ArrayDeque<>());
        Instant agora = Instant.now();
        synchronized (f) {
            while (!f.isEmpty() && Duration.between(f.peekFirst(), agora).compareTo(Duration.ofMinutes(1)) > 0) f.pollFirst();
            if (f.size() >= FALHAS_POR_MINUTO) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas tentativas.");
        }
        Optional<Cluster> c = service.autenticarPonte(token, ip);
        if (c.isEmpty()) {
            synchronized (f) { f.addLast(agora); }
            if (falhas.size() > 5000) falhas.clear();
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "Não autorizado.");
        }
        return c.get();
    }

    private static Integer inteiro(Object o) {
        return o instanceof Number n ? n.intValue() : null;
    }

    private Map<String, Object> politica(Cluster c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("namespaces", c.namespaces());
        m.put("tipos", c.tipos());
        m.put("secretsNamespaces", c.tipos().contains("secrets") ? c.segredos().namespaces() : List.of());
        m.put("revelarSecrets", c.segredos().revelar() && c.tipos().contains("secrets"));
        Escrita e = c.escrita();
        m.put("escrita", Map.of("ligada", e.ligada(), "namespaces", e.namespaces(), "acoes", e.acoes(), "maxReplicas", e.maxReplicas()));
        return m;
    }

    /** Primeiro contato (e a cada reconexão): confirma o token e devolve a política de leitura do cluster. */
    @PostMapping("/conectar")
    public Map<String, Object> conectar(@RequestHeader(value = HEADER_TOKEN, required = false) String token,
                                        @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                        @RequestBody(required = false) Map<String, Object> body) {
        Cluster c = autenticar(token, ip);
        service.ponteViva(c, inteiro(body == null ? null : body.get("pingMs")), ip);
        service.acessoSecrets(c, body == null ? null : body.get("acessoSecrets"));
        if (body != null && body.get("somenteLeitura") instanceof Boolean ro) hub.somenteLeitura(c.id(), ro);
        return Map.of("cluster", c.nome(), "politica", politica(c), "esperaSegundos", ESPERA.toSeconds());
    }

    /** Long polling: devolve os pedidos de leitura (ou lista vazia depois de ~25 s) e a política atual. */
    @PostMapping("/poll")
    public Map<String, Object> poll(@RequestHeader(value = HEADER_TOKEN, required = false) String token,
                                    @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                    @RequestBody(required = false) Map<String, Object> body) throws InterruptedException {
        Cluster c = autenticar(token, ip);
        service.ponteViva(c, inteiro(body == null ? null : body.get("pingMs")), ip);
        service.acessoSecrets(c, body == null ? null : body.get("acessoSecrets"));
        if (body != null && body.get("somenteLeitura") instanceof Boolean ro) hub.somenteLeitura(c.id(), ro);
        List<PonteHub.Pedido> pedidos = hub.aguardar(c.id(), ESPERA);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PonteHub.Pedido p : pedidos) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("verbo", p.verbo());
            m.put("tipo", p.tipo());
            m.put("namespace", p.namespace());
            m.put("nome", p.nome());
            m.put("params", p.params());
            out.add(m);
        }
        return Map.of("pedidos", out, "politica", politica(c));
    }

    /** Resposta a um pedido. O id só vale para o cluster dono do token. */
    @PostMapping("/resposta")
    public ResponseEntity<Void> resposta(@RequestHeader(value = HEADER_TOKEN, required = false) String token,
                                         @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                         @RequestBody Map<String, Object> body) {
        Cluster c = autenticarToken(token, ip);
        String id = body.get("id") instanceof String s ? s : "";
        // Resultado de uma aplicação (ou do rollout) é aceito mesmo fora da janela: o patch já foi enviado.
        if ("rollout".equals(id) && body.get("rollout") instanceof Map<?, ?> r) {
            escrita.rollout(c, r);
            return ResponseEntity.noContent().build();
        }
        if (!hub.aplicacaoPendente(c.id(), id)) service.exigirJanela(c);
        boolean ok = Boolean.TRUE.equals(body.get("ok"));
        Integer status = inteiro(body.get("status"));
        String erro = body.get("erro") instanceof String s ? s.substring(0, Math.min(300, s.length())) : null;
        PonteHub.Resposta r = new PonteHub.Resposta(ok, status == null ? (ok ? 200 : 500) : status, ok ? body.get("dados") : null, erro);
        if (!ok && "recusado".equals(body.get("motivo"))) {
            service.auditarPonte(c, "ponte_recusou", erro == null ? "" : erro);
        }
        return hub.responder(c.id(), id, r) ? ResponseEntity.noContent().build() : ResponseEntity.status(HttpStatus.GONE).build();
    }

    /** Foto resumida de um tipo de recurso (a Ponte observa o cluster e empurra quando algo muda). */
    @PostMapping("/foto")
    public Map<String, Object> foto(@RequestHeader(value = HEADER_TOKEN, required = false) String token,
                                    @RequestHeader(value = "X-Client-IP", required = false) String ip,
                                    @RequestBody Map<String, Object> body) {
        Cluster c = autenticar(token, ip);
        service.ponteViva(c, null, ip);
        String tipo = body.get("tipo") instanceof String s ? s : "";
        List<Map<String, Object>> itens = new ArrayList<>();
        if (body.get("itens") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    m.forEach((k, v) -> item.put(String.valueOf(k), v));
                    itens.add(item);
                }
            }
        }
        int n = service.receberFoto(c, tipo, itens);
        if (n < 0) throw new BusinessException(HttpStatus.FORBIDDEN, "Tipo fora da lista deste cluster.");
        return Map.of("recebidos", n);
    }
}
