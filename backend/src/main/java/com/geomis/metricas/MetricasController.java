package com.geomis.metricas;

import com.geomis.agent.CredencialService;
import com.geomis.common.BusinessException;
import com.geomis.metricas.ClaudeCodeJanelas.Evento;
import com.geomis.metricas.FaixaNormal.Faixa;
import com.geomis.metricas.InfraStore.Ponto;
import com.geomis.usuarios.Atual;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Módulo Métricas (REGRAS.md 22). Consumo de IA: de cada usuário, só o dele. Infraestrutura, anomalias, Claude Code,
 * preços e parâmetros: só o admin (conferido aqui, a cada chamada).
 */
@RestController
@RequestMapping("/api/metricas")
public class MetricasController {
    public record PrecoReq(String modelo, double entradaMi, double saidaMi) {}
    public record ModeloReq(String modelo) {}

    private final MetricasIaService ia;
    private final PrecoService precos;
    private final InfraStore infra;
    private final AnomaliaService anomalias;
    private final MetricasConfig config;
    private final ClaudeCodeLeitor claudeCode;
    private final CredencialService credenciais;

    public MetricasController(MetricasIaService ia, PrecoService precos, InfraStore infra, AnomaliaService anomalias,
                              MetricasConfig config, ClaudeCodeLeitor claudeCode, CredencialService credenciais) {
        this.ia = ia;
        this.precos = precos;
        this.infra = infra;
        this.anomalias = anomalias;
        this.config = config;
        this.claudeCode = claudeCode;
        this.credenciais = credenciais;
    }

    static boolean admin(Authentication a) {
        return a != null && a.getAuthorities().stream().anyMatch(g -> "ROLE_ADMIN".equals(g.getAuthority()));
    }

    static void exigirAdmin(Authentication a) {
        if (!admin(a)) throw new BusinessException(HttpStatus.FORBIDDEN, "Só o administrador vê as métricas de infraestrutura.");
    }

    // ---------- consumo de IA (cada usuário vê o próprio) ----------

    @GetMapping("/ia")
    public ConsumoIa.Resumo consumo(@RequestParam(defaultValue = "hoje") String periodo, @RequestParam(required = false) String provedor) {
        return ia.resumo(Atual.email(), periodo, provedor);
    }

    /** Média diária, gráfico por dia e projeção do mês. De cada usuário, só o dele; o total de todos é só do admin. */
    @GetMapping("/ia/media")
    public MediaDiaria.Resumo media(Authentication auth, @RequestParam(required = false) String provedor,
                                    @RequestParam(required = false) String modelo, @RequestParam(required = false) String origem,
                                    @RequestParam(defaultValue = "meu") String escopo) {
        return ia.media(dono(auth, escopo), provedor, modelo, origem);
    }

    @GetMapping("/ia/csv")
    public Map<String, String> csv(Authentication auth, @RequestParam(required = false) String provedor,
                                   @RequestParam(required = false) String modelo, @RequestParam(required = false) String origem,
                                   @RequestParam(defaultValue = "meu") String escopo) {
        return ia.csv(dono(auth, escopo), provedor, modelo, origem);
    }

    /** O dono das linhas pedidas: quem está logado, ou null (todos somados), que só o admin pode pedir. */
    private static String dono(Authentication auth, String escopo) {
        if ("total".equals(escopo)) {
            exigirAdmin(auth);
            return null;
        }
        if (!"meu".equals(escopo)) throw new BusinessException("Escopo inválido (meu ou total).");
        return Atual.email();
    }

    @GetMapping("/ia/precos")
    public List<CustoIa.Preco> precos() {
        return precos.lista();
    }

    @PutMapping("/ia/precos")
    public List<CustoIa.Preco> salvarPreco(Authentication auth, @RequestBody PrecoReq req) {
        exigirAdmin(auth);
        precos.salvar(req.modelo(), req.entradaMi(), req.saidaMi());
        return precos.lista();
    }

    @PostMapping("/ia/precos/remover")
    public List<CustoIa.Preco> removerPreco(Authentication auth, @RequestBody ModeloReq req) {
        exigirAdmin(auth);
        precos.remover(req.modelo());
        return precos.lista();
    }

    // ---------- fluxo ao vivo e detalhe do nó (admin) ----------

    @GetMapping("/fluxo")
    public Map<String, Object> fluxo(Authentication auth) {
        exigirAdmin(auth);
        Instant agora = Instant.now();
        List<AnomaliaService.Anomalia> ativas = anomalias.listar("ativas");
        List<Map<String, Object>> nos = new ArrayList<>();
        for (Series.No no : Series.NOS) {
            Series.Serie principal = Series.achar(no.principal()).orElseThrow();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", no.id());
            m.put("rotulo", no.rotulo());
            var ultimo = infra.ultimo(principal.id(), agora.minus(Duration.ofMinutes(3)));
            m.put("metrica", Map.of("rotulo", principal.rotulo(), "unidade", principal.unidade(), "valor", ultimo.map(Ponto::valor).orElse(-1.0)));
            m.put("temValor", ultimo.isPresent());
            List<AnomaliaService.Anomalia> doNo = ativas.stream().filter(a -> a.no().equals(no.id()) && "aberta".equals(a.estado())).toList();
            // sonda de saúde em erro já pinta o nó; a anomalia crítica só abre depois de N minutos assim
            boolean sondaEmErro = Series.doNo(no.id()).stream().filter(s -> s.id().equals(Series.API_SAUDE) || s.id().equals(Series.BANCO_SAUDE))
                    .anyMatch(s -> infra.ultimo(s.id(), agora.minus(Duration.ofMinutes(2))).map(p -> p.valor() < 1).orElse(false));
            m.put("estado", sondaEmErro || doNo.stream().anyMatch(a -> Gravidade.CRITICO.equals(a.severidade())) ? "erro" : !doNo.isEmpty() ? "lento" : ultimo.isPresent() ? "saudavel" : "sem_dados");
            nos.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nos", nos);
        // uma cascata (banco → API → cliente) conta como um problema só
        out.put("anomaliasAbertas", Cascata.problemasAbertos(ativas));
        out.put("criticas", Cascata.problemasAbertos(ativas, Gravidade.CRITICO));
        out.put("avisos", Cascata.problemasAbertos(ativas, Gravidade.AVISO));
        out.put("aprendendo", anomalias.emAprendizado(agora).size() > 0);
        out.put("geradoEm", agora.toString());
        return out;
    }

    @GetMapping("/no/{id}")
    public Map<String, Object> no(Authentication auth, @PathVariable String id, @RequestParam(defaultValue = "24") int horas) {
        exigirAdmin(auth);
        Series.No no = Series.NOS.stream().filter(n -> n.id().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Nó desconhecido."));
        if (!Set.of(1, 6, 24, 168).contains(horas)) throw new BusinessException("Janela inválida (1, 6, 24 ou 168 horas).");
        Instant agora = Instant.now();
        Instant desde = agora.minus(Duration.ofHours(horas));
        List<Map<String, Object>> series = new ArrayList<>();
        for (Series.Serie s : Series.doNo(id)) {
            List<Ponto> pontos = infra.pontos(s.id(), desde, horas > 6);
            Faixa agoraFaixa = anomalias.faixaPronta(s.id(), agora);
            List<Map<String, Object>> banda = new ArrayList<>();
            if (agoraFaixa != null) {
                double sig = config.num("sigmas");
                for (Ponto p : pontos) {
                    Faixa f = anomalias.faixaPronta(s.id(), p.ts());
                    if (f == null) continue;
                    // a área desenhada é a mesma da decisão: piso de desvio, volume mínimo e direção da série
                    double d = sig * FaixaNormal.desvioEfetivo(f, s.regra());
                    double min = s.regra().direcao() == FaixaNormal.Direcao.ACIMA ? 0 : Math.max(0, f.media() - d);
                    banda.add(Map.of("ts", p.ts().toString(), "min", min, "max", Math.max(f.media() + d, s.regra().minimo())));
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.id());
            m.put("rotulo", s.rotulo());
            m.put("unidade", s.unidade());
            m.put("aprendendo", agoraFaixa == null);
            m.put("limiteFixo", s.fixos().max());
            m.put("ultimo", infra.ultimo(s.id(), agora.minus(Duration.ofMinutes(3))).map(Ponto::valor).orElse(null));
            m.put("pontos", pontos.stream().map(p -> Map.of("ts", p.ts().toString(), "v", p.valor())).toList());
            m.put("banda", banda);
            series.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", no.id());
        out.put("rotulo", no.rotulo());
        out.put("series", series);
        out.put("anomalias", anomalias.listar("todas").stream().filter(a -> a.no().equals(id)).limit(20).toList());
        return out;
    }

    // ---------- anomalias (admin) ----------

    @GetMapping("/anomalias")
    public List<AnomaliaService.Anomalia> anomalias(Authentication auth, @RequestParam(defaultValue = "ativas") String filtro) {
        exigirAdmin(auth);
        if (!Set.of("ativas", "resolvidas", "todas").contains(filtro)) throw new BusinessException("Filtro inválido.");
        return anomalias.listar(filtro);
    }

    @PostMapping("/anomalias/{id}/silenciar")
    public Map<String, Object> silenciar(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        anomalias.silenciar(id);
        return Map.of("ok", true);
    }

    @PostMapping("/anomalias/{id}/tarefa")
    public Map<String, Object> tarefa(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        return Map.of("tarefaId", anomalias.criarTarefa(id));
    }

    // ---------- parâmetros (admin) ----------

    @GetMapping("/config")
    public Map<String, String> config(Authentication auth) {
        exigirAdmin(auth);
        return config.todos();
    }

    @PutMapping("/config")
    public Map<String, String> salvarConfig(Authentication auth, @RequestBody Map<String, String> novos) {
        exigirAdmin(auth);
        config.salvar(novos);
        return config.todos();
    }

    // ---------- Claude Code (admin): tudo estimativa ----------

    @GetMapping("/claude-code")
    public Map<String, Object> claudeCode(Authentication auth) {
        exigirAdmin(auth);
        Instant agora = Instant.now();
        ZoneId zona = config.zona();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("estimativa", true);
        ClaudeCodeLeitor.Leitura leitura = claudeCode.ler(agora, 8);
        if (leitura.eventos().isEmpty()) {
            out.put("semDados", true);
            out.put("motivo", leitura.motivoSemDados());
            return out;
        }
        List<Evento> ev = leitura.eventos();
        out.put("semDados", false);
        double limSessao = config.num("claude_limite_sessao"), limSemana = config.num("claude_limite_semana"), limOpus = config.num("claude_limite_opus");

        ClaudeCodeJanelas.Sessao s = ClaudeCodeJanelas.sessao(ev, agora);
        Map<String, Object> sessao = new LinkedHashMap<>();
        if (s != null) {
            sessao.put("ativa", s.ativa());
            sessao.put("inicio", s.inicio().toString());
            sessao.put("reset", s.reset().toString());
            sessao.put("tokens", s.tokens());
            sessao.put("limite", limSessao);
            sessao.put("pct", limSessao > 0 ? s.tokens() * 100.0 / limSessao : null);
            if (s.ativa()) {
                var p = ClaudeCodeJanelas.projetar(s.tokens(), (long) limSessao, s.inicio(), s.reset(), agora);
                if (p != null && p.antesDoReset()) {
                    DateTimeFormatter hm = DateTimeFormatter.ofPattern("HH:mm").withZone(zona);
                    sessao.put("aviso", "Nesse ritmo a sessão chega a 100% às " + hm.format(p.esgotaEm()) + ", antes do reset às " + hm.format(p.reset()) + " (estimativa).");
                }
            }
        }
        out.put("sessao", sessao);

        Instant inicioSemana = ClaudeCodeJanelas.ultimoResetSemanal(agora, DayOfWeek.of((int) config.num("claude_reset_dia")), (int) config.num("claude_reset_hora"), zona);
        long semana = ClaudeCodeJanelas.tokensDesde(ev, inicioSemana, agora, false);
        long opus = ClaudeCodeJanelas.tokensDesde(ev, inicioSemana, agora, true);
        out.put("semana", Map.of("inicio", inicioSemana.toString(), "reset", inicioSemana.plus(Duration.ofDays(7)).toString(), "tokens", semana,
                "limite", limSemana, "pct", limSemana > 0 ? semana * 100.0 / limSemana : (Object) "—"));
        out.put("opus", Map.of("tokens", opus, "limite", limOpus, "pct", limOpus > 0 ? opus * 100.0 / limOpus : (Object) "—"));
        return out;
    }
}
