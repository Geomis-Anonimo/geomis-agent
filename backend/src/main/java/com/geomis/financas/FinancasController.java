package com.geomis.financas;

import com.geomis.common.BusinessException;
import com.geomis.usuarios.Atual;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/** API do módulo Finanças (REGRAS.md 26). Sempre no espaço de quem está logado ({@link Atual}); o admin não vê o dos outros. */
@RestController
@RequestMapping("/api/financas")
public class FinancasController {
    public record CredencialReq(String clientId, String clientSecret) {
        @Override
        public String toString() {
            return "CredencialReq[oculta]";
        }
    }

    public record ConexaoReq(String itemId, String apelido) {}
    public record ContaReq(String nome, Long saldoInicialCents) {}
    public record ObservacaoReq(String observacao) {}

    private final FinancasService service;

    public FinancasController(FinancasService service) {
        this.service = service;
    }

    private static Map<String, Object> ok() {
        return Map.of("ok", true);
    }

    @GetMapping("/visao")
    public FinancasService.Visao visao() {
        return service.visao(Atual.email());
    }

    @GetMapping("/config")
    public FinancasService.Config config() {
        return service.config(Atual.email());
    }

    @PutMapping("/credencial")
    public Map<String, Object> salvar(@RequestBody CredencialReq r) {
        service.salvarCredencial(Atual.email(), r.clientId(), r.clientSecret());
        return ok();
    }

    @PostMapping("/credencial/testar")
    public FinancasService.CredencialDto testar() {
        return service.testar(Atual.email());
    }

    @DeleteMapping("/credencial")
    public Map<String, Object> apagarCredencial() {
        service.apagarCredencial(Atual.email());
        return ok();
    }

    @PostMapping("/conexoes/validar")
    public List<FinancasService.ContaAchada> validar(@RequestBody ConexaoReq r) {
        return service.validar(Atual.email(), r.itemId());
    }

    @PostMapping("/conexoes")
    public Map<String, Object> criar(@RequestBody ConexaoReq r) {
        return Map.of("id", service.criarConexao(Atual.email(), r.itemId(), r.apelido()));
    }

    @PutMapping("/conexoes/{id}")
    public Map<String, Object> editar(@PathVariable long id, @RequestBody ConexaoReq r) {
        service.editarConexao(Atual.email(), id, r.apelido(), r.itemId());
        return ok();
    }

    @DeleteMapping("/conexoes/{id}")
    public Map<String, Object> apagar(@PathVariable long id) {
        service.apagarConexao(Atual.email(), id);
        return ok();
    }

    @PostMapping("/sincronizar")
    public Map<String, Object> sincronizar() {
        service.sincronizar(Atual.email());
        return ok();
    }

    @PostMapping("/contas")
    public Map<String, Object> criarConta(@RequestBody ContaReq r) {
        return Map.of("id", service.criarConta(Atual.email(), r.nome(), r.saldoInicialCents()));
    }

    @PutMapping("/contas/{id}")
    public Map<String, Object> editarConta(@PathVariable long id, @RequestBody ContaReq r) {
        service.editarConta(Atual.email(), id, r.nome(), r.saldoInicialCents());
        return ok();
    }

    @DeleteMapping("/contas/{id}")
    public Map<String, Object> apagarConta(@PathVariable long id) {
        service.apagarConta(Atual.email(), id);
        return ok();
    }

    @PostMapping("/lancamentos")
    public Map<String, Object> lancar(@RequestBody FinancasService.Lancamento l) {
        return Map.of("id", service.lancar(Atual.email(), l));
    }

    @PutMapping("/lancamentos/{id}")
    public Map<String, Object> editarLancamento(@PathVariable long id, @RequestBody FinancasService.Lancamento l) {
        service.editarLancamento(Atual.email(), id, l);
        return ok();
    }

    @DeleteMapping("/lancamentos/{id}")
    public Map<String, Object> apagarLancamento(@PathVariable long id) {
        service.apagarLancamento(Atual.email(), id);
        return ok();
    }

    @PutMapping("/transacoes/{id}/observacao")
    public Map<String, Object> anotar(@PathVariable long id, @RequestBody ObservacaoReq r) {
        service.anotar(Atual.email(), id, r.observacao());
        return ok();
    }

    static LocalDate data(String v) {
        if (v == null || v.isBlank()) return null;
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            throw new BusinessException("Data inválida.");
        }
    }

    private static String um(String v, String a, String b) {
        return a.equals(v) || b.equals(v) ? v : null;
    }

    @GetMapping("/extrato")
    public FinancasService.Extrato extrato(@RequestParam(required = false) String de, @RequestParam(required = false) String ate,
                                           @RequestParam(required = false) Long conta, @RequestParam(required = false) String sentido,
                                           @RequestParam(required = false) String situacao, @RequestParam(required = false) String fonte,
                                           @RequestParam(required = false) String q, @RequestParam(defaultValue = "1") int pagina) {
        var filtro = new FinancasStore.Filtro(data(de), data(ate), conta, um(sentido, "ENTRADA", "SAIDA"),
                um(situacao, "LANCADA", "PENDENTE"), um(fonte, "pluggy", "manual"), q, null);
        return service.extrato(Atual.email(), filtro, pagina);
    }

    @GetMapping("/faturas")
    public List<FinancasService.FaturaDto> faturas() {
        return service.faturas(Atual.email());
    }

    /** Sem {@code fatura}: a aberta (estimada) do cartão. */
    @GetMapping("/fatura")
    public FinancasService.FaturaDetalhe fatura(@RequestParam long conta, @RequestParam(required = false) Long fatura) {
        return service.fatura(Atual.email(), conta, fatura);
    }

    @GetMapping("/investimentos")
    public List<FinancasStore.Investimento> investimentos() {
        return service.investimentos(Atual.email());
    }
}
