package com.geomis.k8s;

import com.geomis.tools.MiniJson;
import com.geomis.usuarios.Atual;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Propostas de mudança no cluster (fase 3, REGRAS.md 24). Só o admin (SecurityConfig: /api/devops/**) e tudo do dono logado.
 * Não existe rota de excluir, aplicar YAML, cordon ou drain. Respostas nunca carregam valor de Secret.
 */
@RestController
@RequestMapping("/api/devops")
public class EscritaController {
    public record ProporReq(String acao, String namespace, String nome, Map<String, Object> params) {
        @Override public String toString() { return "ProporReq[" + acao + " " + namespace + "/" + nome + "]"; }
    }
    public record AprovarReq(String hash, Long clusterId, String senha, Boolean confirmarParar) {
        @Override public String toString() { return "AprovarReq[]"; }
    }

    private final EscritaService escrita;
    private final ClusterService clusters;

    public EscritaController(EscritaService escrita, ClusterService clusters) {
        this.escrita = escrita;
        this.clusters = clusters;
    }

    @PostMapping("/clusters/{id}/propostas")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> propor(@PathVariable long id, @RequestBody ProporReq req) {
        return detalhe(escrita.propor(Atual.email(), Atual.email(), "painel", id, req.acao(), req.namespace(), req.nome(), req.params()));
    }

    @GetMapping("/propostas")
    public List<Map<String, Object>> listar(@RequestParam(required = false) Boolean historico) {
        return escrita.listar(Atual.email(), Boolean.TRUE.equals(historico)).stream().map(this::resumo).toList();
    }

    @GetMapping("/propostas/{id}")
    public ResponseEntity<Map<String, Object>> obter(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detalhe(escrita.exigir(Atual.email(), id)));
    }

    @PostMapping("/propostas/{id}/aprovar")
    public Map<String, Object> aprovar(@PathVariable long id, @RequestBody AprovarReq req) {
        return detalhe(escrita.aprovar(Atual.email(), Atual.email(), id,
                new EscritaService.Aprovacao("painel", req.hash(), req.clusterId(), req.senha(), Boolean.TRUE.equals(req.confirmarParar()))));
    }

    @PostMapping("/propostas/{id}/recusar")
    public Map<String, Object> recusar(@PathVariable long id) {
        return detalhe(escrita.recusar(Atual.email(), Atual.email(), id, "painel"));
    }

    @PostMapping("/propostas/{id}/desfazer")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> desfazer(@PathVariable long id) {
        return detalhe(escrita.desfazer(Atual.email(), Atual.email(), id));
    }

    private Map<String, Object> resumo(Proposta p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("clusterId", p.clusterId());
        m.put("cluster", p.clusterNome());
        m.put("ambiente", p.ambiente());
        m.put("acao", p.acao());
        m.put("tipo", p.tipo());
        m.put("namespace", p.namespace());
        m.put("nome", p.nome());
        m.put("recurso", p.recurso());
        m.put("resumo", p.resumo());
        m.put("status", p.status());
        m.put("origem", p.origem());
        m.put("pedidaPor", p.pedidaPor());
        m.put("decididoPor", p.decididoPor());
        m.put("canal", p.canal());
        m.put("criadaEm", p.criadaEm().toString());
        m.put("expiraEm", p.expiraEm().toString());
        m.put("decididaEm", p.decididaEm() == null ? null : p.decididaEm().toString());
        m.put("segundos", Math.max(0, java.time.Duration.between(escrita.agora(), p.expiraEm()).toSeconds()));
        m.put("hash", p.hash());
        m.put("parar", p.parar());
        m.put("rollout", p.rollout());
        m.put("rolloutDetalhe", p.rolloutDetalhe());
        m.put("detalhe", p.detalhe());
        m.put("podeDesfazer", Proposta.APLICADA.equals(p.status()) && p.inverso() != null);
        m.put("desfazId", p.desfazId());
        return m;
    }

    private Map<String, Object> detalhe(Proposta p) {
        Map<String, Object> m = resumo(p);
        m.put("linhas", MiniJson.parseObject(p.diff()).get("linhas"));
        m.put("resourceVersion", p.resourceVersion());
        m.put("caminhos", p.caminhos().isEmpty() ? List.of() : List.of(p.caminhos().split("\n")));
        Optional<Cluster> c = clusters.listar(p.owner()).stream().filter(x -> x.id() == p.clusterId()).findFirst();
        m.put("janelaAberta", c.map(clusters::janelaAberta).orElse(false));
        m.put("escritaLiberada", c.map(x -> x.escrita().ligada() && x.escrita().namespaces().contains(p.namespace())
                && x.escrita().acoes().contains(EscritaService.ACOES.get(p.acao()).grupo())).orElse(false));
        // ConfigMap e Secret não reiniciam pods: a tela mostra quem usa e oferece uma proposta separada de reinício
        List<String> quemUsa = new ArrayList<>();
        if (c.isPresent() && !"deployments".equals(p.tipo())) {
            for (Ligacoes.Grupo g : clusters.ligacoes(c.get(), p.tipo(), p.namespace(), p.nome()))
                for (var alvo : g.itens()) if ("deployments".equals(alvo.tipo())) quemUsa.add(alvo.nome());
        }
        m.put("quemUsa", quemUsa.stream().distinct().toList());
        return m;
    }
}
