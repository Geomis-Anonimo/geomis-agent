package com.geomis.k8s;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Regras do módulo DevOps (REGRAS.md 24). Todo acesso vai por {@code owner}: um dono nunca enxerga o cluster de outro.
 * Só leitura (get, list, watch); Secrets não existem; a Ponte é a única que fala com o cluster.
 */
@Service
public class ClusterService {
    public static final Set<String> AMBIENTES = Set.of("prod", "hml", "dev", "outro");
    public static final int MAX_CLUSTERS = 20;
    public static final int LINHAS_PADRAO = 200;
    public static final int LINHAS_MAX = 1000;
    private static final Duration LIMITE_LEITURA = Duration.ofSeconds(20);
    private static final Duration GRAVAR_VISTO_A_CADA = Duration.ofSeconds(30);
    private static final java.util.regex.Pattern IP = java.util.regex.Pattern.compile("[0-9a-fA-F:.]{3,45}");

    public record Dados(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips) {}

    public record Criado(Cluster cluster, String token) {}

    private final ClusterStore store;
    private final PonteHub hub;
    private final Map<Long, Instant> gravadoEm = new ConcurrentHashMap<>();
    private Supplier<Instant> relogio = Instant::now;

    public ClusterService(ClusterStore store, PonteHub hub) {
        this.store = store;
        this.hub = hub;
    }

    void relogio(Supplier<Instant> r) { this.relogio = r; }

    // ---------- cadastro ----------

    public Criado criar(String owner, String quem, Dados d) {
        if (store.listar(owner).size() >= MAX_CLUSTERS) throw new BusinessException("Limite de " + MAX_CLUSTERS + " clusters.");
        Dados v = validar(d);
        String token = PonteToken.gerar();
        Cluster c = store.criar(new Cluster(null, owner, v.nome(), v.ambiente(), v.descricao(), v.namespaces(), v.tipos(), v.ips(),
                PonteToken.hash(token), PonteToken.fim(token), false, false, null, null, Instant.now()));
        store.auditar(owner, c.id(), c.nome(), quem, "painel", "cluster_criado", c.ambiente());
        return new Criado(c, token);
    }

    public Cluster editar(String owner, String quem, long id, Dados d) {
        Cluster atual = exigir(owner, id);
        Dados v = validar(d);
        Cluster novo = atual.comDados(v.nome(), v.ambiente(), v.descricao(), v.namespaces(), v.tipos(), v.ips());
        store.atualizar(novo);
        store.auditar(owner, id, novo.nome(), quem, "painel", "cluster_editado", "");
        // a política mudou: a Ponte reconecta e recebe a nova (ela relê no próximo poll)
        return novo;
    }

    public Criado regenerarToken(String owner, String quem, long id) {
        Cluster atual = exigir(owner, id);
        String token = PonteToken.gerar();
        Cluster novo = atual.comToken(PonteToken.hash(token), PonteToken.fim(token), false);
        store.atualizar(novo);
        hub.desconectar(id);
        store.auditar(owner, id, atual.nome(), quem, "painel", "token_regenerado", "");
        return new Criado(novo, token);
    }

    public Cluster revogar(String owner, String quem, long id) {
        Cluster atual = exigir(owner, id);
        Cluster novo = atual.comToken(null, null, true);
        store.atualizar(novo);
        hub.desconectar(id);
        store.auditar(owner, id, atual.nome(), quem, "painel", "token_revogado", "");
        return novo;
    }

    public void remover(String owner, String quem, long id) {
        Cluster atual = exigir(owner, id);
        store.remover(owner, id);
        hub.desconectar(id);
        store.auditar(owner, null, atual.nome(), quem, "painel", "cluster_removido", "");
    }

    public void definirPadrao(String owner, String quem, Long id) {
        if (id != null) exigir(owner, id);
        store.definirPadrao(owner, id);
        store.auditar(owner, id, null, quem, "painel", "cluster_padrao", "");
    }

    public List<Cluster> listar(String owner) {
        return store.listar(owner);
    }

    public Cluster exigir(String owner, long id) {
        return store.porId(owner, id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Cluster não encontrado."));
    }

    public List<ClusterStore.Auditoria> auditoria(String owner, Long clusterId, int limite) {
        if (clusterId != null) exigir(owner, clusterId);
        return store.auditoria(owner, clusterId, limite);
    }

    /** Cluster pelo nome (chat). Sem nome: o padrão, ou o único; com vários e sem padrão, pergunta (nunca escolhe sozinho). */
    public Cluster resolverParaChat(String owner, String nome) {
        List<Cluster> todos = store.listar(owner);
        if (todos.isEmpty()) throw new BusinessException("Nenhum cluster cadastrado no módulo DevOps.");
        if (nome != null && !nome.isBlank()) {
            String alvo = com.geomis.common.Text.fold(nome.trim());
            List<Cluster> achou = todos.stream().filter(c -> com.geomis.common.Text.fold(c.nome()).equals(alvo)).toList();
            if (achou.isEmpty()) achou = todos.stream().filter(c -> com.geomis.common.Text.fold(c.nome()).contains(alvo)).toList();
            if (achou.size() == 1) return achou.get(0);
            throw new BusinessException(achou.isEmpty() ? "Não achei o cluster \"" + nome.trim() + "\". " + opcoes(todos)
                    : "Mais de um cluster combina com \"" + nome.trim() + "\". " + opcoes(achou));
        }
        if (todos.size() == 1) return todos.get(0);
        Optional<Cluster> padrao = todos.stream().filter(Cluster::padrao).findFirst();
        if (padrao.isPresent()) return padrao.get();
        throw new BusinessException("Em qual cluster? " + opcoes(todos));
    }

    private static String opcoes(List<Cluster> l) {
        return "Clusters: " + String.join(", ", l.stream().map(c -> c.nome() + " (" + c.ambiente() + ")").toList()) + ".";
    }

    static Dados validar(Dados d) {
        String nome = d.nome() == null ? "" : d.nome().trim();
        if (nome.isEmpty() || nome.length() > 60) throw new BusinessException("Informe o nome do cluster (até 60 caracteres).");
        if (d.ambiente() == null || !AMBIENTES.contains(d.ambiente())) throw new BusinessException("Ambiente deve ser prod, hml, dev ou outro.");
        String desc = d.descricao() == null ? "" : d.descricao().trim();
        if (desc.length() > 300) throw new BusinessException("Descrição com até 300 caracteres.");
        List<String> ns = d.namespaces() == null ? List.of() : d.namespaces().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (ns.size() > 50) throw new BusinessException("No máximo 50 namespaces.");
        for (String n : ns) if (!LeituraPolicy.nomeValido(n)) throw new BusinessException("Namespace inválido: " + n);
        List<String> tipos = d.tipos() == null || d.tipos().isEmpty() ? LeituraPolicy.TIPOS : d.tipos().stream().map(String::trim).distinct().toList();
        for (String t : tipos) if (!LeituraPolicy.TIPOS.contains(t)) throw new BusinessException("Tipo de recurso fora da fase 1: " + t + ".");
        List<String> ips = d.ips() == null ? List.of() : d.ips().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (ips.size() > 10) throw new BusinessException("No máximo 10 IPs de origem.");
        for (String ip : ips) if (!IP.matcher(ip).matches()) throw new BusinessException("IP inválido: " + ip);
        return new Dados(nome, d.ambiente(), desc, ns, tipos, ips);
    }

    // ---------- Ponte ----------


    /** Confere o token (formato, hash, revogação, IP de origem). Vazio = recusado; o motivo não é revelado. */
    public Optional<Cluster> autenticarPonte(String token, String ip) {
        if (!PonteToken.formatoValido(token)) return Optional.empty();
        String hash = PonteToken.hash(token);
        return store.porTokenHash(hash)
                .filter(c -> c.temTokenAtivo() && PonteToken.iguais(c.tokenHash(), hash))
                .filter(c -> c.ips().isEmpty() || (ip != null && c.ips().contains(ip)));
    }

    /** A Ponte pediu pedidos / avisou que está viva. Grava a última conexão no máximo a cada 30 s. */
    public void ponteViva(Cluster c, Integer pingMs, String ip) {
        boolean estavaOff = hub.visto(c.id(), pingMs);
        if (estavaOff) store.auditar(c.owner(), c.id(), c.nome(), "ponte", "ponte", "ponte_conectou", ip == null ? "" : ip);
        Instant agora = relogio.get();
        Instant g = gravadoEm.get(c.id());
        if (estavaOff || g == null || Duration.between(g, agora).compareTo(GRAVAR_VISTO_A_CADA) >= 0) {
            gravadoEm.put(c.id(), agora);
            store.marcarConexao(c.id(), agora, pingMs);
        }
    }

    public void auditarPonte(Cluster c, String acao, String detalhe) {
        store.auditar(c.owner(), c.id(), c.nome(), "ponte", "ponte", acao, detalhe);
    }

    /** Foto empurrada pela Ponte: o que está fora do tipo ou do namespace permitido é descartado aqui também. */
    public int receberFoto(Cluster c, String tipo, List<Map<String, Object>> itens) {
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo)) return -1;
        List<Map<String, Object>> ok = new ArrayList<>();
        boolean cluster = LeituraPolicy.SEM_NAMESPACE.contains(tipo);
        for (Map<String, Object> m : itens) {
            if (!(m.get("nome") instanceof String n) || n.isBlank()) continue;
            String ns = m.get("namespace") instanceof String s ? s : null;
            if (!cluster && !LeituraPolicy.namespacePermitido(c.namespaces(), ns)) continue;
            if ("namespaces".equals(tipo) && !LeituraPolicy.namespacePermitido(c.namespaces(), n)) continue;
            ok.add(m);
        }
        hub.guardarFoto(c.id(), tipo, ok);
        return ok.size();
    }

    // ---------- leitura (painel e chat) ----------

    public PonteHub.Estado estado(Cluster c) {
        return hub.estado(c.id());
    }

    public long versao(Cluster c) {
        return hub.versao(c.id());
    }

    public Optional<PonteHub.Foto> foto(Cluster c, String tipo) {
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo)) return Optional.empty();
        return hub.foto(c.id(), tipo);
    }

    public VisaoGeral.Resumo visao(Cluster c) {
        return VisaoGeral.calcular(foto(c, "nodes"), foto(c, "pods"), foto(c, "deployments"), foto(c, "events"), foto(c, "namespaces"));
    }

    /** Detalhe (objeto completo, sem managedFields e com valores sensíveis mascarados). Passa pela Ponte. */
    public Object detalhe(Cluster c, String quem, String origem, String tipo, String ns, String nome) {
        validarAlvo(c, tipo, ns, nome, true);
        PonteHub.Resposta r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "get", tipo, vazio(ns), nome, Map.of()), LIMITE_LEITURA);
        store.auditar(c.owner(), c.id(), c.nome(), quem, origem, "ver_" + tipo, (ns == null ? "" : ns + "/") + nome);
        return aceitar(r).dados() == null ? Map.of() : MascaraSegredos.mascararObjeto(r.dados());
    }

    /** Últimas N linhas de log de um pod, com máscara de segredos (Ponte e backend). */
    public String logs(Cluster c, String quem, String origem, String ns, String pod, String container, Integer linhas) {
        return logs(c, quem, origem, ns, pod, container, linhas, false);
    }

    /** {@code anterior} = log da execução anterior do container (útil em pods que reiniciaram). */
    public String logs(Cluster c, String quem, String origem, String ns, String pod, String container, Integer linhas, boolean anterior) {
        validarAlvo(c, "pods", ns, pod, true);
        if (container != null && !container.isBlank() && !LeituraPolicy.nomeValido(container)) throw new BusinessException("Nome de container inválido.");
        int n = linhas == null ? LINHAS_PADRAO : Math.max(1, Math.min(linhas, LINHAS_MAX));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("linhas", n);
        if (container != null && !container.isBlank()) params.put("container", container);
        if (anterior) params.put("previous", true);
        PonteHub.Resposta r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "get", "pods/log", ns, pod, params), LIMITE_LEITURA);
        store.auditar(c.owner(), c.id(), c.nome(), quem, origem, "logs_pod", ns + "/" + pod + " (" + n + " linhas)");
        Object d = aceitar(r).dados();
        String texto = d instanceof Map<?, ?> m && m.get("texto") instanceof String s ? s : "";
        if (texto.length() > 300_000) texto = texto.substring(texto.length() - 300_000);
        return MascaraSegredos.mascarar(texto);
    }

    private PonteHub.Resposta aceitar(PonteHub.Resposta r) {
        if (!r.ok()) {
            HttpStatus st = r.status() == 403 ? HttpStatus.FORBIDDEN : r.status() == 404 ? HttpStatus.NOT_FOUND
                    : r.status() == 429 ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY;
            throw new BusinessException(st, r.erro() == null || r.erro().isBlank() ? "A Ponte recusou a leitura." : r.erro());
        }
        return r;
    }

    private static String vazio(String s) { return s == null ? "" : s; }

    /** Tipo e namespace precisam estar na lista do cluster; o nome segue o padrão do Kubernetes. */
    static void validarAlvo(Cluster c, String tipo, String ns, String nome, boolean exigeNome) {
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo)) throw new BusinessException(HttpStatus.FORBIDDEN, "Tipo de recurso fora da lista deste cluster.");
        boolean semNs = LeituraPolicy.SEM_NAMESPACE.contains(tipo);
        if (!semNs) {
            if (ns == null || !LeituraPolicy.nomeValido(ns)) throw new BusinessException("Informe um namespace válido.");
            if (!LeituraPolicy.namespacePermitido(c.namespaces(), ns)) throw new BusinessException(HttpStatus.FORBIDDEN, "Namespace fora da lista deste cluster.");
        } else if ("namespaces".equals(tipo) && nome != null && !LeituraPolicy.namespacePermitido(c.namespaces(), nome)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "Namespace fora da lista deste cluster.");
        }
        if (exigeNome && !LeituraPolicy.nomeValido(nome)) throw new BusinessException("Nome inválido.");
    }
}
