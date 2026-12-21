package com.geomis.k8s;

import com.geomis.auth.SenhaService;
import com.geomis.common.BusinessException;
import com.geomis.notify.NotificationService;
import com.geomis.tools.MiniJson;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Escrita no cluster (fase 3, REGRAS.md 24): nada é aplicado sem um diff mostrado e aprovado pelo dono.
 * proposta (a Ponte monta o patch, faz dry-run e devolve o diff) → aprovação (uso único, 5 min, presa a cluster + recurso +
 * hash do diff + resourceVersion) → aplicação (a Ponte reconfere tudo). Não há delete nem apply de YAML em caminho nenhum.
 *
 * O pedido com os valores (inclusive o de Secret) vive SÓ na memória deste serviço até aplicar ou expirar: nunca vai para
 * banco, log, auditoria nem resposta. Ao reiniciar o backend, as pendentes não podem mais ser aplicadas (é refazer).
 */
@Service
public class EscritaService {
    public static final Duration VALIDADE = Duration.ofMinutes(5);
    static final Duration LIMITE_PONTE = Duration.ofSeconds(30);
    static final int SENHA_POR_MINUTO = 10;
    private static final Duration ROLLOUT_SEM_RESPOSTA = Duration.ofMinutes(12);
    private static final Pattern IMAGEM = Pattern.compile("(?i)[a-z0-9][a-z0-9._\\-/:]{0,300}(@sha256:[0-9a-f]{64})?");
    private static final Pattern QUANTIDADE = Pattern.compile("[0-9]+(\\.[0-9]+)?(m|k|Ki|M|Mi|G|Gi|T|Ti)?");
    private static final Pattern ENV_NOME = Pattern.compile("[-._a-zA-Z][-._a-zA-Z0-9]{0,252}");
    private static final Pattern LINHA_SECRET = Pattern.compile(" {2}[-._a-zA-Z0-9]{1,253}: ••••");
    private static final Pattern TAMANHO = Pattern.compile("\\d{1,9} B");

    /** Ação → tipo do recurso e botão liga/desliga. A lista é fixa: o que não está aqui não existe. */
    record Acao(String grupo, String tipo) {}

    static final Map<String, Acao> ACOES = Map.of(
            "reiniciar", new Acao("reiniciar", "deployments"),
            "escalar", new Acao("escalar", "deployments"),
            "rollback", new Acao("rollback", "deployments"),
            "pausar", new Acao("pausar", "deployments"),
            "imagem", new Acao("deployment", "deployments"),
            "env", new Acao("deployment", "deployments"),
            "resources", new Acao("deployment", "deployments"),
            "configmap", new Acao("configmap", "configmaps"),
            "secret", new Acao("secret", "secrets"));

    private final ClusterService clusters;
    private final ClusterStore clusterStore;
    private final PropostaStore store;
    private final PonteHub hub;
    private final BiPredicate<String, String> senhaConfere;
    private final Consumer<Proposta> avisar;
    private final Limite limite = new Limite();
    /** id da proposta → pedido com os valores. Só memória. */
    private final Map<Long, Map<String, Object>> pedidos = new ConcurrentHashMap<>();
    private Supplier<Instant> relogio = Instant::now;

    @Autowired
    public EscritaService(ClusterService clusters, ClusterStore clusterStore, PropostaStore store, PonteHub hub,
                          SenhaService senhas, NotificationService notificacoes) {
        this(clusters, clusterStore, store, hub, senhas::confere, p -> notificacoes.notifyAsync(aviso(p)));
    }

    /** Para testes. */
    EscritaService(ClusterService clusters, ClusterStore clusterStore, PropostaStore store, PonteHub hub,
                   BiPredicate<String, String> senhaConfere, Consumer<Proposta> avisar) {
        this.clusters = clusters;
        this.clusterStore = clusterStore;
        this.store = store;
        this.hub = hub;
        this.senhaConfere = senhaConfere;
        this.avisar = avisar;
    }

    void relogio(Supplier<Instant> r) { this.relogio = r; }

    Instant agora() { return relogio.get(); }

    /** Resumo curto para o dono, SEM valores. Secrets não passam por aqui (só o painel). */
    static NotificationService.Notice aviso(Proposta p) {
        String titulo = "🔐 Mudança no cluster #" + p.id();
        String corpo = titulo + "\n" + p.clusterNome() + " (" + p.ambiente() + ") · " + p.namespace() + "/" + p.recurso() + "\n"
                + semValores(p.acao()) + (p.parar() ? "\n⚠️ Escala para ZERO: isso para o serviço." : "") + "\n\n"
                + "Veja o diff no painel (DevOps › Propostas).\n"
                + "/aprovar-acao " + p.id() + (p.parar() ? " parar" : "") + "  ou  /recusar-acao " + p.id() + "\nExpira em " + VALIDADE.toMinutes() + " min.";
        return new NotificationService.Notice(NotificationService.Event.APROVACAO, titulo, corpo, "/devops?proposta=" + p.id());
    }

    static String semValores(String acao) {
        return switch (acao) {
            case "reiniciar" -> "Reiniciar o rollout";
            case "escalar" -> "Mudar o número de réplicas";
            case "rollback" -> "Voltar para uma revisão anterior";
            case "pausar" -> "Pausar ou retomar o rollout";
            case "imagem" -> "Trocar a imagem de um container";
            case "env" -> "Alterar variáveis de ambiente";
            case "resources" -> "Alterar requests e limits";
            case "configmap" -> "Alterar chaves de ConfigMap";
            default -> "Alterar chaves de Secret";
        };
    }

    // ---------- propor ----------

    public Proposta propor(String owner, String quem, String origem, long clusterId, String acao, String ns, String nome,
                           Map<String, Object> params) {
        return propor(owner, quem, origem, clusterId, acao, ns, nome, params, null);
    }

    private Proposta propor(String owner, String quem, String origem, long clusterId, String acao, String ns, String nome,
                            Map<String, Object> params, Long desfazId) {
        Cluster c = clusters.exigir(owner, clusterId);
        Acao def = acao == null ? null : ACOES.get(acao);
        if (def == null) throw new BusinessException(HttpStatus.FORBIDDEN, "Ação fora da lista. Não existe excluir, aplicar YAML, cordon nem drain.");
        boolean chat = "chat".equals(origem);
        if (chat && "secret".equals(acao)) throw new BusinessException(HttpStatus.FORBIDDEN, "Secrets só são editados pelo painel, com senha. Nunca pelo chat.");
        clusters.exigirJanela(c);
        exigirPermissao(c, def, ns, nome);
        Map<String, Object> pedido = normalizar(c, acao, params == null ? Map.of() : params, chat);

        expirar(owner);
        for (Proposta p : store.listar(owner, false, 200)) {
            if (p.clusterId() == c.id() && p.tipo().equals(def.tipo()) && p.namespace().equals(ns) && p.nome().equals(nome))
                throw pendente(p.id());
        }

        pedido.put("acao", acao);
        PonteHub.Resposta r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "preparar", "escrita", ns, nome,
                Collections.unmodifiableMap(pedido)), LIMITE_PONTE);
        if (!r.ok()) {
            clusterStore.auditar(owner, c.id(), c.nome(), quem, origem, "proposta_recusada_ponte", acao + " " + ns + "/" + nome);
            HttpStatus st = switch (r.status()) {
                case 400 -> HttpStatus.BAD_REQUEST;
                case 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                case 409 -> HttpStatus.CONFLICT;
                case 422 -> HttpStatus.UNPROCESSABLE_ENTITY;
                default -> HttpStatus.BAD_GATEWAY;
            };
            throw new BusinessException(st, "A Ponte não preparou a mudança: " + MascaraSegredos.mascarar(r.erro() == null ? "sem detalhe" : r.erro()));
        }
        if (!(r.dados() instanceof Map<?, ?> d) || !(d.get("hash") instanceof String hash) || !hash.matches("[0-9a-f]{64}")
                || !(d.get("resourceVersion") instanceof String rv) || rv.length() > 40)
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "A Ponte devolveu uma resposta inesperada. Atualize a Ponte.");

        boolean parar = "escalar".equals(acao) && Integer.valueOf(0).equals(pedido.get("replicas"));
        String diff = MiniJson.stringify(Map.of("linhas", limpar(d.get("linhas"), "secret".equals(acao))));
        String caminhos = d.get("caminhos") instanceof List<?> l ? cortar(String.join("\n", l.stream().map(String::valueOf).toList()), 2000) : "";
        Instant agora = relogio.get();
        Proposta nova = new Proposta(null, owner, c.id(), c.nome(), c.ambiente(), acao, def.tipo(), ns, nome, cortar(resumo(acao, pedido), 500), diff, hash, rv,
                caminhos, parar, origem, quem, Proposta.PENDENTE, null, null, agora, agora.plus(VALIDADE), null, null, null,
                inverso(acao, d.get("inverso")), desfazId, null);
        try {
            nova = store.criar(nova);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(HttpStatus.CONFLICT, "Este recurso já tem uma proposta em aberto. Aprove ou recuse antes.");
        }
        pedidos.put(nova.id(), pedido);
        auditar(nova, quem, origem, "proposta_criada");
        if (!"secret".equals(acao)) avisar.accept(nova); // Secret: só o painel aprova
        return nova;
    }

    private static BusinessException pendente(long id) {
        return new BusinessException(HttpStatus.CONFLICT, "Este recurso já tem a proposta #" + id + " em aberto. Aprove ou recuse antes.");
    }

    /** Travas do cadastro do cluster. Conferidas na proposta e de novo na aprovação (o dono pode ter mudado). */
    private static void exigirPermissao(Cluster c, Acao def, String ns, String nome) {
        Escrita e = c.escrita();
        if (!e.ligada()) throw new BusinessException(HttpStatus.FORBIDDEN, "A escrita está desligada neste cluster.");
        if (!e.acoes().contains(def.grupo())) throw new BusinessException(HttpStatus.FORBIDDEN, "Essa ação está desligada neste cluster.");
        ClusterService.validarAlvo(c, def.tipo(), ns, nome, true);
        if (Escrita.NAMESPACES_SEM_ESCRITA.contains(ns) || !e.namespaces().contains(ns))
            throw new BusinessException(HttpStatus.FORBIDDEN, "O namespace " + ns + " não está liberado para escrita neste cluster.");
    }

    /** Só entram os campos da ação, com o tipo certo. */
    private static Map<String, Object> normalizar(Cluster c, String acao, Map<String, Object> p, boolean chat) {
        Map<String, Object> out = new LinkedHashMap<>();
        switch (acao) {
            case "reiniciar" -> out.put("em", Instant.now().toString());
            case "escalar" -> {
                int n = inteiro(p.get("replicas"), "Informe o número de réplicas.");
                if (n > c.escrita().maxReplicas()) throw new BusinessException("Acima do máximo de " + c.escrita().maxReplicas() + " réplicas deste cluster.");
                out.put("replicas", n);
            }
            case "rollback" -> {
                if (p.get("revisao") != null) out.put("revisao", inteiro(p.get("revisao"), "Revisão inválida."));
            }
            case "pausar" -> {
                if (!(p.get("pausado") instanceof Boolean b)) throw new BusinessException("Informe se é para pausar ou retomar.");
                out.put("pausado", b);
            }
            case "imagem" -> {
                String imagem = p.get("imagem") instanceof String s ? s.trim() : "";
                if (!IMAGEM.matcher(imagem).matches()) throw new BusinessException("Imagem inválida: use registro/nome:tag ou registro/nome@sha256:…");
                out.put("container", container(p));
                out.put("imagem", imagem);
            }
            case "env" -> {
                out.put("container", container(p));
                if (!(p.get("mudancas") instanceof List<?> l) || l.isEmpty() || l.size() > 50) throw new BusinessException("Informe de 1 a 50 variáveis.");
                List<Map<String, Object>> mudancas = new ArrayList<>();
                for (Object o : l) {
                    if (!(o instanceof Map<?, ?> m) || !(m.get("nome") instanceof String n) || !ENV_NOME.matcher(n).matches())
                        throw new BusinessException("Nome de variável inválido.");
                    Object v = m.get("valor");
                    if (v != null && !(v instanceof String)) throw new BusinessException("Valor inválido em " + n + ".");
                    if (chat && v instanceof String s) recusarSensivel(n, s);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("nome", n);
                    item.put("valor", v);
                    mudancas.add(item);
                }
                out.put("mudancas", mudancas);
            }
            case "resources" -> {
                out.put("container", container(p));
                for (String bloco : List.of("requests", "limits")) {
                    if (p.get(bloco) == null) continue;
                    if (!(p.get(bloco) instanceof Map<?, ?> m)) throw new BusinessException("Resources inválidos.");
                    Map<String, Object> novo = new LinkedHashMap<>();
                    m.forEach((k, v) -> {
                        if (!("cpu".equals(k) || "memory".equals(k)) || !(v instanceof String s) || (!s.isEmpty() && !QUANTIDADE.matcher(s).matches()))
                            throw new BusinessException("Quantidade inválida em " + bloco + " (use, por exemplo, 250m ou 512Mi).");
                        novo.put((String) k, v);
                    });
                    if (!novo.isEmpty()) out.put(bloco, novo);
                }
                if (!out.containsKey("requests") && !out.containsKey("limits")) throw new BusinessException("Informe o que mudar em requests ou limits.");
            }
            default -> { // configmap e secret
                if (!(p.get("chaves") instanceof Map<?, ?> m) || m.isEmpty() || m.size() > 20) throw new BusinessException("Informe de 1 a 20 chaves.");
                Map<String, Object> chaves = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    if (!ClusterService.CHAVE.matcher(k).matches()) throw new BusinessException("Nome de chave inválido.");
                    if (!(e.getValue() instanceof String v) || v.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > ClusterService.VALOR_MAX_BYTES)
                        throw new BusinessException("Valor inválido na chave " + k + " (texto de até 64 KB).");
                    if ("secret".equals(acao) && v.isEmpty()) throw new BusinessException("Digite o valor novo de " + k + ".");
                    if (chat) recusarSensivel(k, v);
                    chaves.put(k, v);
                }
                out.put("chaves", chaves);
            }
        }
        return out;
    }

    private static void recusarSensivel(String nome, String valor) {
        Object m = MascaraSegredos.mascararObjeto(Map.of(nome, valor));
        boolean sensivel = !MascaraSegredos.mascarar(valor).equals(valor) || !valor.equals(((Map<?, ?>) m).get(nome)) || valor.contains("<secret_");
        if (sensivel) throw new BusinessException(HttpStatus.FORBIDDEN, "\"" + nome + "\" parece um segredo: altere pelo painel, nunca pelo chat.");
    }

    private static String container(Map<String, Object> p) {
        if (p.get("container") instanceof String s && LeituraPolicy.nomeValido(s)) return s;
        throw new BusinessException("Informe o container.");
    }

    private static int inteiro(Object o, String erro) {
        if (o instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= 0) return n.intValue();
        throw new BusinessException(erro);
    }

    /** Texto para o histórico: nomes do que muda (e números de réplica/revisão), sem valores de env, ConfigMap ou Secret. */
    static String resumo(String acao, Map<String, Object> p) {
        return switch (acao) {
            case "escalar" -> "Escalar para " + p.get("replicas") + " réplica(s)";
            case "rollback" -> p.get("revisao") == null ? "Voltar para a revisão anterior" : "Voltar para a revisão #" + p.get("revisao");
            case "pausar" -> Boolean.TRUE.equals(p.get("pausado")) ? "Pausar o rollout" : "Retomar o rollout";
            case "imagem" -> "Trocar a imagem do container " + p.get("container");
            case "env" -> "Alterar variáveis do container " + p.get("container") + ": "
                    + String.join(", ", ((List<?>) p.get("mudancas")).stream().map(m -> String.valueOf(((Map<?, ?>) m).get("nome"))).toList());
            case "resources" -> "Alterar requests/limits do container " + p.get("container");
            case "configmap", "secret" -> "Alterar chave(s): " + String.join(", ", ((Map<?, ?>) p.get("chaves")).keySet().stream().map(String::valueOf).toList());
            default -> semValores(acao);
        };
    }

    /** Defesa em profundidade: o diff da Ponte só entra no formato esperado; em Secret, só chave mascarada e tamanho. */
    static List<Map<String, Object>> limpar(Object linhas, boolean secret) {
        if (!(linhas instanceof List<?> l) || l.isEmpty() || l.size() > 4000) throw new BusinessException(HttpStatus.BAD_GATEWAY, "A Ponte não devolveu o diff.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : l) {
            if (!(o instanceof Map<?, ?> m) || !(m.get("t") instanceof String t) || !Set.of("=", "-", "+", "@").contains(t) || !(m.get("x") instanceof String x))
                throw new BusinessException(HttpStatus.BAD_GATEWAY, "A Ponte devolveu um diff inválido.");
            Map<String, Object> linha = new LinkedHashMap<>();
            linha.put("t", t);
            if (secret) {
                boolean cabecalho = "@".equals(t) && "data".equals(x);
                if (!cabecalho && !LINHA_SECRET.matcher(x).matches()) throw new BusinessException(HttpStatus.BAD_GATEWAY, "A Ponte devolveu um diff de Secret sem máscara: recusado.");
                linha.put("x", x);
                if (m.get("extra") instanceof String e && TAMANHO.matcher(e).matches()) linha.put("extra", e);
            } else {
                linha.put("x", cortar("@".equals(t) ? x : MascaraSegredos.mascarar(x), 2000));
            }
            if (m.get("n") instanceof Number n) linha.put("n", n.intValue());
            if (m.get("d") instanceof Number n) linha.put("d", n.intValue());
            out.add(linha);
        }
        return out;
    }

    /** Guarda o pedido inverso só se não for Secret e nada nele parecer segredo. */
    private static String inverso(String acao, Object bruto) {
        if ("secret".equals(acao) || !(bruto instanceof Map<?, ?> m) || !(m.get("acao") instanceof String a) || !a.equals(acao)) return null;
        Map<String, Object> copia = new LinkedHashMap<>();
        m.forEach((k, v) -> copia.put(String.valueOf(k), v));
        String json = MiniJson.stringify(copia);
        if (json.length() > 200_000) return null;
        if (copia.get("chaves") instanceof Map<?, ?> chaves)
            for (Map.Entry<?, ?> e : chaves.entrySet())
                if (!(e.getValue() instanceof String v) || !MascaraSegredos.mascararObjeto(Map.of(String.valueOf(e.getKey()), v)).equals(Map.of(String.valueOf(e.getKey()), v))
                        || !MascaraSegredos.mascarar(v).equals(v)) return null;
        if (copia.get("mudancas") instanceof List<?> l)
            for (Object o : l)
                if (o instanceof Map<?, ?> x && x.get("valor") instanceof String v) {
                    Map<String, Object> env = Map.of("name", String.valueOf(x.get("nome")), "value", v);
                    if (!MascaraSegredos.mascararObjeto(env).equals(env)) return null;
                }
        return json;
    }

    // ---------- aprovar, recusar, desfazer ----------

    /** O que o painel manda ao aprovar. Pelo WhatsApp não há hash (vale o que está gravado) nem senha. */
    public record Aprovacao(String canal, String hash, Long clusterId, String senha, boolean confirmarParar) {
        @Override public String toString() { return "Aprovacao[" + canal + "]"; }
    }

    public Proposta aprovar(String owner, String quem, long id, Aprovacao a) {
        Proposta p = exigir(owner, id);
        boolean painel = "painel".equals(a.canal());
        exigirPendente(p);
        if (painel && (!p.hash().equals(a.hash()) || a.clusterId() == null || a.clusterId() != p.clusterId())) {
            throw new BusinessException(HttpStatus.CONFLICT, "A aprovação não é desta proposta (cluster ou diff diferente). Recarregue a tela.");
        }
        if ("secret".equals(p.acao())) {
            if (!painel) throw new BusinessException(HttpStatus.FORBIDDEN, "Edição de Secret só é aprovada no painel, com a senha.");
            if (!limite.tentar("senha:" + quem, SENHA_POR_MINUTO, relogio.get()))
                throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas tentativas de senha. Espere um minuto.");
            if (a.senha() == null || a.senha().isEmpty() || !senhaConfere.test(quem, a.senha())) {
                auditar(p, quem, a.canal(), "aprovacao_negada");
                throw new BusinessException(HttpStatus.FORBIDDEN, "Senha incorreta. Nada foi aplicado.");
            }
        }
        if (p.parar() && !a.confirmarParar()) {
            throw new BusinessException(painel ? "Confirme que escalar para 0 para o serviço."
                    : "Escalar para 0 para o serviço. Para confirmar: /aprovar-acao " + p.id() + " parar");
        }
        Cluster c = clusters.exigir(owner, p.clusterId());
        if (clusters.foraDaJanela(c) != null) {
            encerrar(p, Proposta.EXPIRADA, "a janela de conexão fechou");
            clusters.exigirJanela(c);
        }
        Acao def = ACOES.get(p.acao());
        exigirPermissao(c, def, p.namespace(), p.nome());
        if (!hub.estado(c.id()).conectada()) throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "A Ponte deste cluster está offline.");

        Map<String, Object> pedido;
        synchronized (this) { // limite por hora e uso único sem corrida
            if (store.escritasDesde(owner, c.id(), relogio.get().minus(Duration.ofHours(1))) >= c.escrita().maxPorHora())
                throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Limite de " + c.escrita().maxPorHora() + " escritas por hora neste cluster.");
            pedido = pedidos.get(id);
            if (pedido == null) {
                encerrar(p, Proposta.EXPIRADA, "o Geomis reiniciou e o pedido se perdeu");
                throw new BusinessException(HttpStatus.GONE, "Esta proposta não pode mais ser aplicada. Faça o pedido de novo.");
            }
            if (!store.reivindicar(owner, id, quem, a.canal(), relogio.get()))
                throw new BusinessException(HttpStatus.CONFLICT, "Esta proposta já foi decidida ou expirou.");
            pedidos.remove(id);
        }
        auditar(p, quem, a.canal(), "proposta_aprovada");

        Map<String, Object> params = new LinkedHashMap<>(pedido);
        params.put("hash", p.hash());
        params.put("resourceVersion", p.resourceVersion());
        params.put("proposta", p.id());
        String status = Proposta.FALHOU, rollout = null, detalhe = null;
        try {
            PonteHub.Resposta r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "aplicar", "escrita",
                    p.namespace(), p.nome(), Collections.unmodifiableMap(params)), LIMITE_PONTE);
            if (r.ok()) {
                status = Proposta.APLICADA;
                rollout = r.dados() instanceof Map<?, ?> d && Boolean.TRUE.equals(d.get("rollout")) ? "acompanhando" : "nao_se_aplica";
            } else {
                status = r.status() == 409 ? Proposta.CONFLITO : Proposta.FALHOU;
                detalhe = MascaraSegredos.mascarar(r.erro() == null ? "a Ponte recusou" : r.erro());
                if (r.status() == 503) detalhe += " Confira o cluster antes de refazer.";
            }
        } catch (BusinessException e) {
            detalhe = e.getMessage() + " Confira o cluster antes de refazer.";
        } finally {
            store.concluir(p.id(), status, rollout, detalhe);
        }
        auditar(p, quem, a.canal(), Proposta.APLICADA.equals(status) ? "proposta_aplicada" : Proposta.CONFLITO.equals(status) ? "proposta_conflito" : "proposta_falhou");
        return exigir(owner, id);
    }

    public Proposta recusar(String owner, String quem, long id, String canal) {
        Proposta p = exigir(owner, id);
        exigirPendente(p);
        if (!store.mudar(owner, id, Proposta.PENDENTE, Proposta.RECUSADA, quem, canal, null, relogio.get()))
            throw new BusinessException(HttpStatus.CONFLICT, "Esta proposta já foi decidida.");
        pedidos.remove(id);
        auditar(p, quem, canal, "proposta_recusada");
        return exigir(owner, id);
    }

    /** Cria uma proposta nova com o inverso: passa pelo mesmo fluxo. Nada volta sozinho. */
    public Proposta desfazer(String owner, String quem, long id) {
        Proposta p = exigir(owner, id);
        if (!Proposta.APLICADA.equals(p.status()) || p.inverso() == null)
            throw new BusinessException("Esta mudança não tem desfazer automático.");
        Map<String, Object> inverso = new LinkedHashMap<>(MiniJson.parseObject(p.inverso()));
        inverso.values().removeIf(Objects::isNull);
        inverso.remove("acao");
        // o MiniJson pode ler inteiros como double/long: a normalização aceita qualquer Number inteiro
        return propor(owner, quem, "painel", p.clusterId(), p.acao(), p.namespace(), p.nome(), inverso, p.id());
    }

    public Proposta exigir(String owner, long id) {
        return store.porId(owner, id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Proposta não encontrada."));
    }

    public Optional<Proposta> buscar(String owner, long id) {
        return store.porId(owner, id);
    }

    public List<Proposta> listar(String owner, boolean historico) {
        expirar(owner);
        return store.listar(owner, historico, 100);
    }

    private void exigirPendente(Proposta p) {
        if (Proposta.PENDENTE.equals(p.status()) && !p.expiraEm().isAfter(relogio.get())) {
            encerrar(p, Proposta.EXPIRADA, "passaram os 5 minutos");
            throw new BusinessException(HttpStatus.GONE, "A proposta #" + p.id() + " expirou. Faça o pedido de novo.");
        }
        if (!Proposta.PENDENTE.equals(p.status()))
            throw new BusinessException(HttpStatus.CONFLICT, "A proposta #" + p.id() + " já está " + p.status() + ".");
    }

    private void encerrar(Proposta p, String status, String detalhe) {
        if (store.mudar(p.owner(), p.id(), Proposta.PENDENTE, status, null, null, detalhe, relogio.get())) {
            pedidos.remove(p.id());
            auditar(p, "sistema", "sistema", "proposta_expirada");
        }
    }

    private void expirar(String owner) {
        Instant agora = relogio.get();
        for (Proposta p : store.listar(owner, false, 200))
            if (Proposta.PENDENTE.equals(p.status()) && !p.expiraEm().isAfter(agora)) encerrar(p, Proposta.EXPIRADA, "passaram os 5 minutos");
    }

    /** A cada 15 s: expira pendentes (prazo, janela fechada, cluster removido) e fecha aplicações que ficaram sem resposta. */
    @Scheduled(fixedDelay = 15_000, initialDelay = 20_000)
    public void verificar() {
        Instant agora = relogio.get();
        for (Proposta p : store.abertas()) {
            if (Proposta.PENDENTE.equals(p.status())) {
                Cluster c = clusterStore.porId(p.owner(), p.clusterId()).orElse(null);
                if (!p.expiraEm().isAfter(agora)) encerrar(p, Proposta.EXPIRADA, "passaram os 5 minutos");
                else if (c == null) encerrar(p, Proposta.EXPIRADA, "o cluster foi removido");
                else if (clusters.foraDaJanela(c) != null) encerrar(p, Proposta.EXPIRADA, "a janela de conexão fechou");
            } else if (p.decididaEm() != null && p.decididaEm().isBefore(agora.minus(Duration.ofMinutes(2)))) {
                store.concluir(p.id(), Proposta.FALHOU, null, "Sem resposta da aplicação. Confira o cluster antes de refazer.");
            }
        }
        store.encerrarRollouts(agora.minus(ROLLOUT_SEM_RESPOSTA));
        // valores só ficam na memória enquanto a proposta está em aberto (a ordem evita apagar uma recém-criada)
        List<Long> guardados = new ArrayList<>(pedidos.keySet());
        Set<Long> abertas = new HashSet<>();
        for (Proposta p : store.abertas()) abertas.add(p.id());
        for (Long id : guardados) if (!abertas.contains(id)) pedidos.remove(id);
    }

    /** true se o pedido (com valores) ainda está na memória. Para testes e para a tela. */
    boolean guardado(long id) {
        return pedidos.containsKey(id);
    }

    /** Rollout informado pela Ponte (só vale para proposta do próprio cluster dela). */
    public void rollout(Cluster c, Map<?, ?> r) {
        if (!(r.get("proposta") instanceof Number n) || !(r.get("estado") instanceof String estado) || !("concluido".equals(estado) || "falhou".equals(estado))) return;
        String detalhe = r.get("detalhe") instanceof String s ? MascaraSegredos.mascarar(s) : "";
        if (store.rollout(c.id(), n.longValue(), estado, detalhe))
            clusterStore.auditar(c.owner(), c.id(), c.nome(), "ponte", "ponte", "rollout_" + estado, "#" + n.longValue());
    }

    /** Auditoria do fato: nunca valores. */
    private void auditar(Proposta p, String quem, String origem, String acao) {
        clusterStore.auditar(p.owner(), p.clusterId(), p.clusterNome(), quem, origem, acao,
                "#" + p.id() + " " + p.acao() + " " + p.namespace() + "/" + p.nome() + " hash " + p.hash().substring(0, 8));
    }

    private static String cortar(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }
}
