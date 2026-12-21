package com.geomis.k8s;

import com.geomis.auth.SenhaService;
import com.geomis.common.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Regras do módulo DevOps (REGRAS.md 24). Todo acesso vai por {@code owner}: um dono nunca enxerga o cluster de outro.
 * Só leitura (get, list, watch); a Ponte é a única que fala com o cluster. Secrets: lista só nomes e chaves; o valor de uma chave
 * só sai por {@link #revelarSecret} (admin, senha, taxa, auditado), vive só na memória da requisição e nunca é gravado.
 * Janela de conexão: fora dela o Geomis recusa a Ponte e as leituras (a regra que manda).
 */
@Service
public class ClusterService {
    public static final Set<String> AMBIENTES = Set.of("prod", "hml", "dev", "outro");
    public static final int MAX_CLUSTERS = 20;
    public static final int LINHAS_PADRAO = 200;
    public static final int LINHAS_MAX = 1000;
    private static final Duration LIMITE_LEITURA = Duration.ofSeconds(20);
    private static final Duration GRAVAR_VISTO_A_CADA = Duration.ofSeconds(30);
    static final List<String> CAMPOS_SECRET = List.of("nome", "namespace", "tipoSecret", "estado", "chaves", "chavesLista", "criado");
    private static final java.util.regex.Pattern IP = java.util.regex.Pattern.compile("[0-9a-fA-F:.]{3,45}");

    /** Revelações de Secret por minuto (por cluster e usuário). */
    public static final int REVELAR_POR_MINUTO = 10;
    /** Tentativas de senha ao salvar configuração sensível, por minuto. */
    static final int SENHA_POR_MINUTO = 10;
    static final Pattern CHAVE = Pattern.compile("[-._a-zA-Z0-9]{1,253}");
    private static final Pattern ENV_NOME = Pattern.compile("[-._a-zA-Z][-._a-zA-Z0-9]{0,252}");
    /** Valores maiores que isto não são enviados à tela. */
    static final int VALOR_MAX_BYTES = 65_536;

    public record Dados(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips,
                        Janela janela, Segredos segredos, Escrita escrita) {
        public Dados(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips) {
            this(nome, ambiente, descricao, namespaces, tipos, ips, Janela.SEMPRE, Segredos.NENHUM, Escrita.DESLIGADA);
        }

        public Dados(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips,
                     Janela janela, Segredos segredos) {
            this(nome, ambiente, descricao, namespaces, tipos, ips, janela, segredos, Escrita.DESLIGADA);
        }
    }

    /** Valor revelado: vive só na memória desta resposta. {@code toString} nunca mostra o valor. */
    public record Revelado(String valor, boolean binario, int bytes) {
        @Override public String toString() { return "Revelado[" + bytes + " B]"; }
    }

    /** Último retrato do cluster (hora e contagens), mostrado enquanto está fora da janela. Não guarda recurso nenhum. */
    public record Retrato(Instant em, int nosProntos, int nosTotal, int pods, int alertas) {}

    public record Criado(Cluster cluster, String token) {}

    private final ClusterStore store;
    private final PonteHub hub;
    private final BiPredicate<String, String> senhaConfere;
    private final Map<Long, Instant> gravadoEm = new ConcurrentHashMap<>();
    private final Map<Long, Boolean> janelaAbertaAntes = new ConcurrentHashMap<>();
    private final Map<Long, Retrato> retratos = new ConcurrentHashMap<>();
    private final Limite limite = new Limite();
    private Supplier<Instant> relogio = Instant::now;

    @Autowired
    public ClusterService(ClusterStore store, PonteHub hub, SenhaService senhas) {
        this(store, hub, senhas::confere);
    }

    /** Para testes: quem confere a senha do Geomis. */
    ClusterService(ClusterStore store, PonteHub hub, BiPredicate<String, String> senhaConfere) {
        this.store = store;
        this.hub = hub;
        this.senhaConfere = senhaConfere;
    }

    void relogio(Supplier<Instant> r) { this.relogio = r; }

    Instant agora() { return relogio.get(); }

    // ---------- cadastro ----------

    public Criado criar(String owner, String quem, Dados d) {
        return criar(owner, quem, d, null);
    }

    /** Janela ou Secrets ligados no cadastro pedem a senha do Geomis (reautenticação). */
    public Criado criar(String owner, String quem, Dados d, String senha) {
        if (store.listar(owner).size() >= MAX_CLUSTERS) throw new BusinessException("Limite de " + MAX_CLUSTERS + " clusters.");
        Dados v = validar(d);
        boolean sensivel = v.janela().ativa() || v.tipos().contains("secrets") || v.segredos().revelar() || v.escrita().ligada();
        if (sensivel) exigirSenha(owner, quem, senha, "criar");
        String token = PonteToken.gerar();
        Cluster c = store.criar(new Cluster(null, owner, v.nome(), v.ambiente(), v.descricao(), v.namespaces(), v.tipos(), v.ips(),
                PonteToken.hash(token), PonteToken.fim(token), false, false, null, null, Instant.now(), v.janela(), v.segredos(), v.escrita()));
        store.auditar(owner, c.id(), c.nome(), quem, "painel", "cluster_criado", c.ambiente());
        if (v.janela().ativa()) store.auditar(owner, c.id(), c.nome(), quem, "painel", "janela_alterada", v.janela().resumo());
        if (v.tipos().contains("secrets") || v.segredos().revelar()) store.auditar(owner, c.id(), c.nome(), quem, "painel", "secrets_permissao", resumoSecrets(v));
        if (v.escrita().ligada()) store.auditar(owner, c.id(), c.nome(), quem, "painel", "escrita_permissao", resumoEscrita(v));
        return new Criado(c, token);
    }

    public Cluster editar(String owner, String quem, long id, Dados d) {
        return editar(owner, quem, id, d, null);
    }

    /** Mudar a janela ou as permissões de Secrets pede a senha do Geomis (reautenticação) e é auditado. */
    public Cluster editar(String owner, String quem, long id, Dados d, String senha) {
        Cluster atual = exigir(owner, id);
        Dados v = validar(d);
        boolean janelaMudou = !atual.janela().equals(v.janela());
        boolean secretsMudou = atual.tipos().contains("secrets") != v.tipos().contains("secrets")
                || !atual.segredos().equals(v.segredos());
        boolean escritaMudou = !atual.escrita().equals(v.escrita());
        if (janelaMudou || secretsMudou || escritaMudou) exigirSenha(owner, quem, senha, "editar");
        Cluster novo = atual.comDados(v.nome(), v.ambiente(), v.descricao(), v.namespaces(), v.tipos(), v.ips(), v.janela(), v.segredos(), v.escrita());
        store.atualizar(novo);
        store.auditar(owner, id, novo.nome(), quem, "painel", "cluster_editado", "");
        if (janelaMudou) store.auditar(owner, id, novo.nome(), quem, "painel", "janela_alterada", v.janela().resumo());
        if (secretsMudou) store.auditar(owner, id, novo.nome(), quem, "painel", "secrets_permissao", resumoSecrets(v));
        if (escritaMudou) store.auditar(owner, id, novo.nome(), quem, "painel", "escrita_permissao", resumoEscrita(v));
        // a política mudou: a Ponte reconecta e recebe a nova (ela relê no próximo poll)
        return novo;
    }

    private static String resumoSecrets(Dados v) {
        return "listar=" + (v.tipos().contains("secrets") ? String.join("+", v.segredos().namespaces()) : "não") + " revelar=" + (v.segredos().revelar() ? "sim" : "não");
    }

    private static String resumoEscrita(Dados v) {
        Escrita e = v.escrita();
        return e.ligada() ? "ns=" + String.join("+", e.namespaces()) + " ações=" + String.join("+", e.acoes()) + " réplicas<=" + e.maxReplicas() + " por_hora=" + e.maxPorHora() : "desligada";
    }

    /** Reautenticação: a senha do Geomis de quem está logado. Com limite de tentativas; nunca registra a senha. */
    void exigirSenha(String owner, String quem, String senha, String contexto) {
        if (!limite.tentar("senha:" + quem, SENHA_POR_MINUTO, relogio.get()))
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas tentativas de senha. Espere um minuto.");
        if (senha == null || senha.isEmpty() || !senhaConfere.test(quem, senha)) {
            store.auditar(owner, null, null, quem, "painel", "senha_recusada", contexto);
            throw new BusinessException(HttpStatus.FORBIDDEN, "Senha incorreta. Confirme a senha do Geomis para continuar.");
        }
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
        List<String> tipos = d.tipos() == null || d.tipos().isEmpty() ? LeituraPolicy.TIPOS_PADRAO : d.tipos().stream().map(String::trim).distinct().toList();
        for (String t : tipos) if (!LeituraPolicy.TIPOS.contains(t)) throw new BusinessException("Tipo de recurso fora da lista: " + t + ".");
        List<String> ips = d.ips() == null ? List.of() : d.ips().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (ips.size() > 10) throw new BusinessException("No máximo 10 IPs de origem.");
        for (String ip : ips) if (!IP.matcher(ip).matches()) throw new BusinessException("IP inválido: " + ip);
        Janela janela = d.janela() == null ? Janela.SEMPRE
                : Janela.de(d.janela().ativa(), d.janela().dias(), d.janela().inicioTxt(), d.janela().fimTxt(), d.janela().fuso());
        Segredos seg = d.segredos() == null ? Segredos.NENHUM : d.segredos();
        List<String> sns = seg.namespaces() == null ? List.of() : seg.namespaces().stream().map(String::trim).filter(x -> !x.isEmpty()).distinct().toList();
        if (sns.size() > 50) throw new BusinessException("No máximo 50 namespaces de Secrets.");
        for (String n : sns) {
            if (!LeituraPolicy.nomeValido(n)) throw new BusinessException("Namespace de Secrets inválido: " + n);
            if (!LeituraPolicy.namespacePermitido(ns, n)) throw new BusinessException("O namespace " + n + " não está na lista de namespaces do cluster.");
        }
        boolean lista = tipos.contains("secrets");
        if (lista && sns.isEmpty()) throw new BusinessException("Para listar Secrets, informe os namespaces permitidos (Secrets são lidos por namespace).");
        if (!lista) sns = List.of();
        if (seg.revelar() && !lista) throw new BusinessException("Para permitir revelar valores, ligue antes \"Listar Secrets\".");
        return new Dados(nome, d.ambiente(), desc, ns, tipos, ips, janela, new Segredos(sns, seg.revelar() && lista), validarEscrita(d.escrita(), ns));
    }

    static Escrita validarEscrita(Escrita e, List<String> namespacesDeLeitura) {
        if (e == null) return Escrita.DESLIGADA;
        List<String> ns = e.namespaces() == null ? List.of() : e.namespaces().stream().map(String::trim).filter(x -> !x.isEmpty()).distinct().toList();
        if (ns.size() > 20) throw new BusinessException("No máximo 20 namespaces de escrita.");
        for (String n : ns) {
            if (!LeituraPolicy.nomeValido(n)) throw new BusinessException("Namespace de escrita inválido: " + n);
            if (Escrita.NAMESPACES_SEM_ESCRITA.contains(n)) throw new BusinessException("Namespaces de sistema nunca recebem escrita: " + n);
            if (!LeituraPolicy.namespacePermitido(namespacesDeLeitura, n)) throw new BusinessException("O namespace " + n + " não está na lista de namespaces do cluster.");
        }
        List<String> acoes = e.acoes() == null ? List.of() : e.acoes().stream().distinct().toList();
        for (String a : acoes) if (!Escrita.GRUPOS.contains(a)) throw new BusinessException("Ação fora da lista: " + a + ".");
        if (e.maxReplicas() < 1 || e.maxReplicas() > 1000) throw new BusinessException("Máximo de réplicas entre 1 e 1000.");
        if (e.maxPorHora() < 1 || e.maxPorHora() > 200) throw new BusinessException("Limite de escritas por hora entre 1 e 200.");
        if (e.ligada() && ns.isEmpty()) throw new BusinessException("Para permitir escrita, informe os namespaces de escrita.");
        // ordem fixa: ligar e desligar um botão não conta como mudança
        List<String> ordenadas = Escrita.GRUPOS.stream().filter(acoes::contains).toList();
        return new Escrita(e.ligada(), ns, ordenadas, e.maxReplicas(), e.maxPorHora());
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

    /** A Ponte conta o que a service account dela consegue ler de Secrets além do liberado. Só nomes de namespace são guardados. */
    public void acessoSecrets(Cluster c, Object bruto) {
        if (!(bruto instanceof Map<?, ?> m)) return;
        boolean global = Boolean.TRUE.equals(m.get("global"));
        List<String> ns = new ArrayList<>();
        if (m.get("namespaces") instanceof List<?> l) for (Object o : l)
            if (o instanceof String n && LeituraPolicy.nomeValido(n) && ns.size() < 10) ns.add(n);
        hub.acessoSecrets(c.id(), new PonteHub.AcessoSecrets(global, ns));
    }

    /** Aviso para a tela do cluster, ou nulo. */
    public String avisoSecrets(Cluster c) {
        PonteHub.AcessoSecrets a = hub.acessoSecrets(c.id());
        if (a == null || (!a.global() && a.namespaces().isEmpty())) return null;
        String onde = a.global() ? "em todos os namespaces" : "nos namespaces " + String.join(", ", a.namespaces());
        return "A service account da Ponte consegue ler Secrets " + onde + ", além do que está liberado aqui. Restrinja o acesso no cluster (RBAC).";
    }

    // ---------- janela de conexão ----------

    public boolean janelaAberta(Cluster c) {
        return c.janela().aberta(relogio.get());
    }

    /** "fora da janela, volta às 06:00" ou nulo se está aberta. */
    public String foraDaJanela(Cluster c) {
        return janelaAberta(c) ? null : c.janela().mensagemFora(relogio.get());
    }

    /** A regra que manda: fora da janela nada passa, mesmo com token válido. */
    public void exigirJanela(Cluster c) {
        String f = foraDaJanela(c);
        if (f != null) throw new BusinessException(HttpStatus.LOCKED, "Cluster " + c.nome() + ": " + f + ".");
    }

    public Optional<Retrato> retrato(Cluster c) {
        return Optional.ofNullable(retratos.get(c.id()));
    }

    /**
     * Agendador (a cada 30 s): registra na auditoria a abertura e o fechamento da janela, guarda o retrato antes de fechar e
     * derruba a conexão da Ponte (fila, pedidos e fotos). A primeira vez que vê um cluster só memoriza o estado.
     */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void verificarJanelas() {
        Instant agora = relogio.get();
        List<Cluster> todos = store.listarTodos();
        for (Cluster c : todos) {
            boolean aberta = c.janela().aberta(agora);
            Boolean antes = janelaAbertaAntes.put(c.id(), aberta);
            if (aberta && hub.estado(c.id()).conectada()) guardarRetrato(c);
            if (antes == null || antes == aberta) continue;
            if (aberta) {
                store.auditar(c.owner(), c.id(), c.nome(), "sistema", "sistema", "janela_aberta", c.janela().resumo());
            } else {
                store.auditar(c.owner(), c.id(), c.nome(), "sistema", "sistema", "janela_fechada", "volta às " + c.janela().voltaAs(agora));
                hub.fecharJanela(c.id()); // uma aplicação já enviada termina e é informada
            }
        }
        Set<Long> ids = new HashSet<>();
        for (Cluster c : todos) ids.add(c.id());
        janelaAbertaAntes.keySet().removeIf(id -> !ids.contains(id));
        retratos.keySet().removeIf(id -> !ids.contains(id));
    }

    private void guardarRetrato(Cluster c) {
        VisaoGeral.Resumo r = calcularVisao(c);
        if (r.temDados()) retratos.put(c.id(), new Retrato(relogio.get(), r.nosProntos(), r.nosTotal(), r.pods(), r.alertas()));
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
            if ("secrets".equals(tipo)) {
                // Secrets: só os namespaces liberados e só os campos de resumo (nome, tipo, chaves e tamanhos). Valor nunca entra.
                if (ns == null || !c.segredos().namespaces().contains(ns)) continue;
                Map<String, Object> seguro = new LinkedHashMap<>();
                for (String k : CAMPOS_SECRET) if (m.containsKey(k)) seguro.put(k, m.get(k));
                ok.add(seguro);
                continue;
            }
            ok.add(m);
        }
        hub.guardarFoto(c.id(), tipo, ok);
        return ok.size();
    }

    // ---------- leitura (painel e chat) ----------

    public PonteHub.Estado estado(Cluster c) {
        return hub.estado(c.id());
    }

    public Boolean somenteLeitura(Cluster c) {
        return hub.somenteLeitura(c.id());
    }

    public long versao(Cluster c) {
        return hub.versao(c.id());
    }

    public Optional<PonteHub.Foto> foto(Cluster c, String tipo) {
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo) || !janelaAberta(c)) return Optional.empty();
        return hub.foto(c.id(), tipo);
    }

    public VisaoGeral.Resumo visao(Cluster c) {
        if (!janelaAberta(c)) return VisaoGeral.calcular(t -> Optional.empty());
        VisaoGeral.Resumo r = calcularVisao(c);
        if (r.temDados() && hub.estado(c.id()).conectada()) retratos.put(c.id(), new Retrato(relogio.get(), r.nosProntos(), r.nosTotal(), r.pods(), r.alertas()));
        return r;
    }

    private VisaoGeral.Resumo calcularVisao(Cluster c) {
        return VisaoGeral.calcular(t -> foto(c, t));
    }

    public List<Ligacoes.Grupo> ligacoes(Cluster c, String tipo, String ns, String nome) {
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo) || !janelaAberta(c)) return List.of();
        if (!LeituraPolicy.SEM_NAMESPACE.contains(tipo) && !LeituraPolicy.namespacePermitido(c.namespaces(), ns)) return List.of();
        return Ligacoes.calcular(t -> foto(c, t), tipo, ns, nome);
    }

    /** Detalhe (objeto completo, sem managedFields e com valores sensíveis mascarados). Passa pela Ponte. */
    public Object detalhe(Cluster c, String quem, String origem, String tipo, String ns, String nome) {
        exigirJanela(c);
        validarAlvo(c, tipo, ns, nome, true);
        PonteHub.Resposta r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "get", tipo, vazio(ns), nome, Map.of()), LIMITE_LEITURA);
        store.auditar(c.owner(), c.id(), c.nome(), quem, origem, "ver_" + tipo, (ns == null ? "" : ns + "/") + nome);
        Object dados = aceitar(r).dados();
        if (dados == null) return Map.of();
        return switch (tipo) {
            case "secrets" -> MascaraSegredos.sanitizarSecret(dados);
            case "configmaps" -> MascaraSegredos.mascararConfigMap(dados);
            default -> MascaraSegredos.mascararObjeto(dados);
        };
    }

    /** Últimas N linhas de log de um pod, com máscara de segredos (Ponte e backend). */
    public String logs(Cluster c, String quem, String origem, String ns, String pod, String container, Integer linhas) {
        return logs(c, quem, origem, ns, pod, container, linhas, false);
    }

    /** {@code anterior} = log da execução anterior do container (útil em pods que reiniciaram). */
    public String logs(Cluster c, String quem, String origem, String ns, String pod, String container, Integer linhas, boolean anterior) {
        exigirJanela(c);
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
        if ("secrets".equals(tipo) && !c.segredos().namespaces().contains(ns)) throw new BusinessException(HttpStatus.FORBIDDEN, "Namespace fora da lista de Secrets deste cluster.");
    }

    // ---------- revelar valores (a única exceção da leitura) ----------

    /**
     * Revela o valor de UMA chave de um Secret. Ordem: janela → permissão do cluster → namespace liberado → limite de taxa →
     * senha do Geomis → leitura pela Ponte. Só auditamos o fato (quem, cluster, namespace, Secret, chave): o valor
     * fica só na memória da resposta, nunca em log, banco, cache nem arquivo.
     */
    public Revelado revelarSecret(Cluster c, String quem, String senha, String ns, String nome, String chave) {
        exigirJanela(c);
        if (!c.segredos().revelar() || !c.tipos().contains("secrets"))
            throw new BusinessException(HttpStatus.FORBIDDEN, "Revelar valores de Secrets está desligado neste cluster.");
        validarAlvo(c, "secrets", ns, nome, true);
        if (chave == null || !CHAVE.matcher(chave).matches()) throw new BusinessException("Nome de chave inválido.");
        String alvo = ns + "/" + nome + "#" + chave;
        liberarRevelacao(c, quem, senha, alvo);
        PonteHub.Resposta r;
        try {
            r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "get", "secrets/valor", ns, nome, Map.of("chave", chave)), LIMITE_LEITURA);
        } catch (BusinessException e) {
            store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_falhou", alvo);
            throw e;
        }
        if (!r.ok()) store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_falhou", alvo);
        Revelado v = valorDe(aceitar(r));
        store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_secret", alvo);
        return v;
    }

    /** Valor direto de uma variável de ambiente que a máscara escondeu (pod ou Deployment). Mesmas travas de {@link #revelarSecret}. */
    public Revelado revelarEnv(Cluster c, String quem, String senha, String tipo, String ns, String nome, String container, String env) {
        exigirJanela(c);
        if (!c.segredos().revelar()) throw new BusinessException(HttpStatus.FORBIDDEN, "Revelar valores está desligado neste cluster.");
        if (!"pods".equals(tipo) && !"deployments".equals(tipo)) throw new BusinessException("Só pods e Deployments.");
        validarAlvo(c, tipo, ns, nome, true);
        if (!LeituraPolicy.nomeValido(container)) throw new BusinessException("Nome de container inválido.");
        if (env == null || !ENV_NOME.matcher(env).matches()) throw new BusinessException("Nome de variável inválido.");
        String alvo = tipo + ":" + ns + "/" + nome + "/" + container + "#" + env;
        liberarRevelacao(c, quem, senha, alvo);
        PonteHub.Resposta r;
        try {
            r = hub.chamar(c.id(), new PonteHub.Pedido(UUID.randomUUID().toString(), "get", "env/valor", ns, nome, Map.of("recurso", tipo, "container", container, "env", env)), LIMITE_LEITURA);
        } catch (BusinessException e) {
            store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_falhou", alvo);
            throw e;
        }
        if (!r.ok()) store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_falhou", alvo);
        Revelado v = valorDe(aceitar(r));
        store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_env", alvo);
        return v;
    }

    /** Taxa e senha. Toda tentativa conta na taxa (inclusive a de senha errada), para não dar para adivinhar a senha por aqui. */
    private void liberarRevelacao(Cluster c, String quem, String senha, String alvo) {
        if (!limite.tentar("revelar:" + c.id() + ":" + quem, REVELAR_POR_MINUTO, relogio.get())) {
            store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_limite", alvo);
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "Muitas revelações por minuto (limite " + REVELAR_POR_MINUTO + "). Espere um pouco.");
        }
        if (senha == null || senha.isEmpty() || !senhaConfere.test(quem, senha)) {
            store.auditar(c.owner(), c.id(), c.nome(), quem, "painel", "revelar_negado", alvo);
            throw new BusinessException(HttpStatus.FORBIDDEN, "Senha incorreta. O valor não foi mostrado.");
        }
    }

    private static Revelado valorDe(PonteHub.Resposta r) {
        if (!(r.dados() instanceof Map<?, ?> m)) throw new BusinessException(HttpStatus.BAD_GATEWAY, "A Ponte devolveu uma resposta inesperada.");
        int bytes = m.get("bytes") instanceof Number n ? n.intValue() : 0;
        if (Boolean.TRUE.equals(m.get("binario"))) return new Revelado(null, true, bytes);
        if (!(m.get("valor") instanceof String v)) throw new BusinessException(HttpStatus.NOT_FOUND, "Chave ou variável não encontrada.");
        if (v.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > VALOR_MAX_BYTES) return new Revelado(null, true, bytes);
        return new Revelado(v, false, bytes);
    }
}
