package com.geomis.k8s;

import com.geomis.common.BusinessException;
import com.geomis.usuarios.Atual;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * Módulo DevOps, painel (REGRAS.md 24). Só o admin (SecurityConfig). Tudo é do dono logado ({@link Atual}):
 * outro dono recebe 404, nunca "proibido". Aqui só há leitura; a escrita (proposta e aprovação) fica no {@link EscritaController}.
 */
@RestController
@RequestMapping("/api/devops")
public class DevopsController {
    public record JanelaReq(Boolean ativa, List<Integer> dias, String inicio, String fim, String fuso) {}
    public record SegredosReq(List<String> namespaces, Boolean revelar) {}
    public record EscritaReq(Boolean ligada, List<String> namespaces, List<String> acoes, Integer maxReplicas, Integer maxPorHora) {}
    /** {@code senha}: a senha do Geomis de quem salva; obrigatória só ao mudar a janela, as permissões de Secrets ou de escrita. */
    public record ClusterReq(String nome, String ambiente, String descricao, List<String> namespaces, List<String> tipos, List<String> ips,
                             JanelaReq janela, SegredosReq segredos, EscritaReq escrita, String senha) {
        ClusterService.Dados dados() {
            Janela j = janela == null ? Janela.SEMPRE : Janela.de(Boolean.TRUE.equals(janela.ativa()), janela.dias(), janela.inicio(), janela.fim(), janela.fuso());
            Segredos s = segredos == null ? Segredos.NENHUM : new Segredos(segredos.namespaces(), Boolean.TRUE.equals(segredos.revelar()));
            Escrita w = escrita == null ? Escrita.DESLIGADA : new Escrita(Boolean.TRUE.equals(escrita.ligada()), escrita.namespaces(),
                    escrita.acoes() == null ? Escrita.GRUPOS_PADRAO : escrita.acoes(),
                    escrita.maxReplicas() == null ? Escrita.MAX_REPLICAS_PADRAO : escrita.maxReplicas(),
                    escrita.maxPorHora() == null ? Escrita.MAX_POR_HORA_PADRAO : escrita.maxPorHora());
            return new ClusterService.Dados(nome, ambiente, descricao, namespaces, tipos, ips, j, s, w);
        }
    }
    public record PadraoReq(Boolean padrao) {}
    public record RevelarSecretReq(String namespace, String nome, String chave, String senha) {}
    public record RevelarEnvReq(String tipo, String namespace, String nome, String container, String env, String senha) {}

    private static final Map<String, String> KIND = Map.ofEntries(Map.entry("pods", "Pod"), Map.entry("nodes", "Node"), Map.entry("deployments", "Deployment"),
            Map.entry("namespaces", "Namespace"), Map.entry("statefulsets", "StatefulSet"), Map.entry("daemonsets", "DaemonSet"), Map.entry("jobs", "Job"),
            Map.entry("cronjobs", "CronJob"), Map.entry("configmaps", "ConfigMap"), Map.entry("secrets", "Secret"), Map.entry("services", "Service"),
            Map.entry("ingresses", "Ingress"), Map.entry("pvcs", "PersistentVolumeClaim"), Map.entry("pvs", "PersistentVolume"), Map.entry("storageclasses", "StorageClass"));
    static final int MAX_LINHAS_TELA = 2000;

    private final ClusterService service;

    public DevopsController(ClusterService service) {
        this.service = service;
    }

    /** Estado da Ponte. Fora da janela é "foraDaJanela" (não é erro nem offline) e mostra quando volta e o último retrato. */
    Map<String, Object> ponte(Cluster c, PonteHub.Estado e) {
        Instant visto = e.visto() != null && (c.ultimaConexao() == null || e.visto().isAfter(c.ultimaConexao())) ? e.visto() : c.ultimaConexao();
        boolean fora = !service.janelaAberta(c);
        String estado = fora ? "foraDaJanela" : e.conectada() ? "conectada" : (visto == null ? "aguardando" : "offline");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("estado", estado);
        m.put("pingMs", !fora && e.conectada() ? e.pingMs() : null);
        m.put("visto", visto == null ? null : visto.toString());
        if (fora) {
            m.put("voltaAs", c.janela().voltaAs(service.agora()));
            service.retrato(c).ifPresent(r -> m.put("retrato", Map.of("em", r.em().toString(), "nosProntos", r.nosProntos(), "nosTotal", r.nosTotal(),
                    "pods", r.pods(), "alertas", r.alertas())));
        }
        return m;
    }

    private Map<String, Object> view(Cluster c) {
        PonteHub.Estado e = service.estado(c);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("nome", c.nome());
        m.put("ambiente", c.ambiente());
        m.put("descricao", c.descricao());
        m.put("namespaces", c.namespaces());
        m.put("tipos", c.tipos());
        m.put("ips", c.ips());
        m.put("padrao", c.padrao());
        m.put("tokenAtivo", c.temTokenAtivo());
        m.put("revogado", c.revogado());
        m.put("tokenFim", c.tokenFim());
        Janela j = c.janela();
        Map<String, Object> jm = new LinkedHashMap<>();
        jm.put("ativa", j.ativa());
        jm.put("dias", j.dias());
        jm.put("inicio", j.inicioTxt());
        jm.put("fim", j.fimTxt());
        jm.put("fuso", j.fuso());
        jm.put("aberta", service.janelaAberta(c));
        m.put("janela", jm);
        m.put("segredos", Map.of("namespaces", c.segredos().namespaces(), "revelar", c.segredos().revelar()));
        m.put("avisoSecrets", service.avisoSecrets(c));
        Escrita w = c.escrita();
        m.put("escrita", Map.of("ligada", w.ligada(), "namespaces", w.namespaces(), "acoes", w.acoes(), "maxReplicas", w.maxReplicas(), "maxPorHora", w.maxPorHora()));
        m.put("ponteSomenteLeitura", service.somenteLeitura(c));
        m.put("ponte", ponte(c, e));
        if (e.conectada() && service.janelaAberta(c)) {
            VisaoGeral.Resumo r = service.visao(c);
            m.put("nos", Map.of("prontos", r.nosProntos(), "total", r.nosTotal()));
            m.put("pods", r.pods());
            m.put("alertas", r.alertas());
            m.put("temDados", r.temDados());
        } else {
            m.put("temDados", false);
        }
        return m;
    }

    @GetMapping("/clusters")
    public List<Map<String, Object>> listar() {
        return service.listar(Atual.email()).stream().map(this::view).toList();
    }

    @PostMapping("/clusters")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> criar(@RequestBody ClusterReq req) {
        ClusterService.Criado c = service.criar(Atual.email(), Atual.email(), req.dados(), req.senha());
        return Map.of("cluster", view(c.cluster()), "token", c.token());
    }

    @GetMapping("/clusters/{id}")
    public Map<String, Object> obter(@PathVariable long id) {
        return view(service.exigir(Atual.email(), id));
    }

    @PutMapping("/clusters/{id}")
    public Map<String, Object> editar(@PathVariable long id, @RequestBody ClusterReq req) {
        return view(service.editar(Atual.email(), Atual.email(), id, req.dados(), req.senha()));
    }

    @DeleteMapping("/clusters/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remover(@PathVariable long id) {
        service.remover(Atual.email(), Atual.email(), id);
    }

    /** Gera um token novo (o antigo deixa de valer na hora). O token só aparece nesta resposta. */
    @PostMapping("/clusters/{id}/token")
    public Map<String, Object> regenerar(@PathVariable long id) {
        ClusterService.Criado c = service.regenerarToken(Atual.email(), Atual.email(), id);
        return Map.of("cluster", view(c.cluster()), "token", c.token());
    }

    @PostMapping("/clusters/{id}/revogar")
    public Map<String, Object> revogar(@PathVariable long id) {
        return view(service.revogar(Atual.email(), Atual.email(), id));
    }

    @PutMapping("/clusters/{id}/padrao")
    public List<Map<String, Object>> padrao(@PathVariable long id, @RequestBody PadraoReq req) {
        service.definirPadrao(Atual.email(), Atual.email(), Boolean.TRUE.equals(req.padrao()) ? id : null);
        return listar();
    }

    /** Consulta leve que o painel repete a cada poucos segundos: só recarrega as listas quando o número muda. */
    @GetMapping("/clusters/{id}/versao")
    public Map<String, Object> versao(@PathVariable long id) {
        Cluster c = service.exigir(Atual.email(), id);
        return Map.of("versao", service.versao(c), "ponte", ponte(c, service.estado(c)));
    }

    @GetMapping("/clusters/{id}/visao")
    public Map<String, Object> visao(@PathVariable long id) {
        Cluster c = service.exigir(Atual.email(), id);
        VisaoGeral.Resumo r = service.visao(c);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ponte", ponte(c, service.estado(c)));
        m.put("nos", Map.of("prontos", r.nosProntos(), "total", r.nosTotal()));
        m.put("pods", r.pods());
        m.put("podsPorEstado", r.podsPorEstado());
        m.put("alertas", r.alertas());
        m.put("alertasLista", r.alertasLista());
        m.put("avisoSecrets", service.avisoSecrets(c));
        m.put("eventosRecentes", r.eventosRecentes());
        m.put("deployments", r.deployments());
        m.put("namespaces", r.namespaces());
        Map<String, Integer> contagens = new LinkedHashMap<>();
        for (String t : LeituraPolicy.TIPOS) service.foto(c, t).ifPresent(f -> contagens.put(t, f.itens().size()));
        m.put("contagens", contagens);
        m.put("temDados", r.temDados());
        return m;
    }

    /** Lista de um tipo, vinda da foto que a Ponte empurrou (sem pergunta ao cluster). Busca e filtros aqui. */
    @GetMapping("/clusters/{id}/recursos/{tipo}")
    public Map<String, Object> recursos(@PathVariable long id, @PathVariable String tipo, @RequestParam(required = false) String namespace,
                                        @RequestParam(required = false) String estado, @RequestParam(required = false) String q) {
        Cluster c = service.exigir(Atual.email(), id);
        if (!LeituraPolicy.tipoPermitido(c.tipos(), tipo)) throw new BusinessException(HttpStatus.FORBIDDEN, "Tipo de recurso fora da lista deste cluster.");
        Optional<PonteHub.Foto> foto = service.foto(c, tipo);
        String busca = q == null ? "" : com.geomis.common.Text.fold(q.trim());
        List<Map<String, Object>> todos = foto.map(PonteHub.Foto::itens).orElse(List.of());
        List<Map<String, Object>> filtrado = new ArrayList<>();
        for (Map<String, Object> it : todos) {
            if (namespace != null && !namespace.isBlank() && !"namespaces".equals(tipo) && !namespace.equals(it.get("namespace"))) continue;
            if (estado != null && !estado.isBlank() && !estado.equals(String.valueOf(it.get("estado")))) continue;
            if (!busca.isEmpty() && !com.geomis.common.Text.fold(String.valueOf(it.get("nome"))).contains(busca)) continue;
            filtrado.add(it);
        }
        boolean eventos = "events".equals(tipo);
        if (eventos) filtrado.sort(Comparator.comparing((Map<String, Object> e) -> String.valueOf(e.getOrDefault("ultima", ""))).reversed());
        else filtrado.sort(Comparator.comparing((Map<String, Object> e) -> alertaPrimeiro(e)).thenComparing(e -> String.valueOf(e.get("nome"))));
        List<Map<String, Object>> pagina = filtrado.size() > MAX_LINHAS_TELA ? filtrado.subList(0, MAX_LINHAS_TELA) : filtrado;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("itens", pagina);
        out.put("total", todos.size());
        out.put("filtrados", filtrado.size());
        out.put("atualizadoEm", foto.map(f -> f.em().toString()).orElse(null));
        out.put("ponte", ponte(c, service.estado(c)));
        return out;
    }

    private static int alertaPrimeiro(Map<String, Object> e) {
        return e.get("alerta") instanceof String a && !a.isBlank() ? 0 : 1;
    }

    /** Objeto completo (aba YAML e Resumo). Namespace "-" ou vazio para nós e namespaces. */
    @GetMapping("/clusters/{id}/detalhe")
    public Object detalhe(@PathVariable long id, @RequestParam String tipo, @RequestParam(required = false) String namespace, @RequestParam String nome) {
        Cluster c = service.exigir(Atual.email(), id);
        return service.detalhe(c, Atual.email(), "painel", tipo, namespace, nome);
    }

    @GetMapping("/clusters/{id}/logs")
    public Map<String, Object> logs(@PathVariable long id, @RequestParam String namespace, @RequestParam String nome,
                                    @RequestParam(required = false) String container, @RequestParam(required = false) Integer linhas,
                                    @RequestParam(required = false) Boolean anterior) {
        Cluster c = service.exigir(Atual.email(), id);
        String texto = service.logs(c, Atual.email(), "painel", namespace, nome, container, linhas, Boolean.TRUE.equals(anterior));
        return Map.of("texto", texto, "mascara", true);
    }

    /** Eventos de um recurso, a partir da foto de eventos. */
    @GetMapping("/clusters/{id}/eventos-de")
    public List<Map<String, Object>> eventosDe(@PathVariable long id, @RequestParam String tipo, @RequestParam(required = false) String namespace, @RequestParam String nome) {
        Cluster c = service.exigir(Atual.email(), id);
        String kind = KIND.get(tipo);
        if (kind == null) return List.of();
        String alvo = kind + "/" + nome;
        return service.foto(c, "events").map(PonteHub.Foto::itens).orElse(List.of()).stream()
                .filter(e -> alvo.equals(e.get("objeto")) && (namespace == null || namespace.isBlank() || namespace.equals(e.get("namespace"))))
                .sorted(Comparator.comparing((Map<String, Object> e) -> String.valueOf(e.getOrDefault("ultima", ""))).reversed())
                .limit(50).toList();
    }

    /** Ligações com clique entre recursos (Service → pods, Ingress → Service, PVC → pods, pod → dono, "Usado por"). */
    @GetMapping("/clusters/{id}/ligacoes")
    public List<Ligacoes.Grupo> ligacoes(@PathVariable long id, @RequestParam String tipo, @RequestParam(required = false) String namespace, @RequestParam String nome) {
        return service.ligacoes(service.exigir(Atual.email(), id), tipo, namespace, nome);
    }

    /**
     * Revela o valor de UMA chave de Secret. POST (a senha e o valor nunca vão na URL); resposta sem cache. O valor só existe
     * nesta resposta: não é gravado em log, banco, histórico nem cache, e a IA nunca o vê.
     */
    @PostMapping("/clusters/{id}/secrets/revelar")
    public ResponseEntity<Map<String, Object>> revelarSecret(@PathVariable long id, @RequestBody RevelarSecretReq req) {
        Cluster c = service.exigir(Atual.email(), id);
        return semCache(service.revelarSecret(c, Atual.email(), req.senha(), req.namespace(), req.nome(), req.chave()));
    }

    /** Valor direto de uma variável de ambiente mascarada (pod ou Deployment). Mesmas travas da revelação de Secret. */
    @PostMapping("/clusters/{id}/envs/revelar")
    public ResponseEntity<Map<String, Object>> revelarEnv(@PathVariable long id, @RequestBody RevelarEnvReq req) {
        Cluster c = service.exigir(Atual.email(), id);
        return semCache(service.revelarEnv(c, Atual.email(), req.senha(), req.tipo(), req.namespace(), req.nome(), req.container(), req.env()));
    }

    private static ResponseEntity<Map<String, Object>> semCache(ClusterService.Revelado v) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("valor", v.valor());
        corpo.put("binario", v.binario());
        corpo.put("bytes", v.bytes());
        corpo.put("segundos", 30);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(corpo);
    }

    @GetMapping("/clusters/{id}/auditoria")
    public List<Map<String, Object>> auditoria(@PathVariable long id) {
        return service.auditoria(Atual.email(), id, 50).stream().map(DevopsController::linha).toList();
    }

    private static Map<String, Object> linha(ClusterStore.Auditoria a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("quem", a.quem());
        m.put("origem", a.origem());
        m.put("acao", a.acao());
        m.put("detalhe", a.detalhe());
        m.put("em", a.em().toString());
        m.put("cluster", a.clusterNome());
        return m;
    }
}
