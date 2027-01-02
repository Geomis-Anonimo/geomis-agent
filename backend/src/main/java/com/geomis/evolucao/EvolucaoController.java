package com.geomis.evolucao;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Evolução do código (REGRAS.md 18). Só pelo painel: sessão do admin + X-Service-Token do BFF. */
@RestController
@RequestMapping("/api/evolucao")
public class EvolucaoController {
    public record NovoPedido(@NotBlank @Size(max = 120) String titulo, @NotBlank @Size(max = 20_000) String texto,
                            @Size(max = 120) String modulo,
                            @Size(max = 10) List<Anexo> anexos,
                            @Size(max = 10) List<ReferenciasSites.Selecao> sites) {}
    public record NovaMensagem(@NotBlank @Size(max = 20_000) String texto, @Size(max = 10) List<Anexo> anexos,
                              @Size(max = 10) List<ReferenciasSites.Selecao> sites) {}

    private final EvolucaoService service;
    private final com.geomis.docagente.DocAgenteService docAgente;

    public EvolucaoController(EvolucaoService service, com.geomis.docagente.DocAgenteService docAgente) {
        this.service = service;
        this.docAgente = docAgente;
    }

    @GetMapping
    public EvolucaoService.Estado estado(@RequestParam(defaultValue = "10") int feitos) {
        docAgente.garantir(); // a área Sistema/Módulos (módulos do campo "Módulo") existe para o dono (REGRAS.md 15.3)
        return service.estado(feitos);
    }

    @PostMapping
    public EvolucaoService.Detalhe criar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NovoPedido req) {
        return service.criar(jwt.getSubject(), req.titulo(), req.texto(), req.modulo(), req.anexos(), req.sites());
    }

    @GetMapping("/{id}")
    public EvolucaoService.Detalhe abrir(@PathVariable UUID id) {
        return service.abrir(id);
    }

    @PostMapping("/{id}/mensagens")
    public EvolucaoService.Detalhe mensagem(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody NovaMensagem req) {
        return service.mensagem(jwt.getSubject(), id, req.texto(), req.anexos(), req.sites());
    }

    /** confirmarCore: o admin viu a lista de arquivos do core no PR e confirmou (REGRAS.md 18.3). */
    public record Aprovacao(Boolean confirmarCore) {}

    @PostMapping("/{id}/aprovar")
    public EvolucaoService.Detalhe aprovar(@PathVariable UUID id, @RequestBody(required = false) Aprovacao req) {
        return service.aprovar(id, req != null && Boolean.TRUE.equals(req.confirmarCore()));
    }

    @PostMapping("/{id}/rejeitar")
    public EvolucaoService.Detalhe rejeitar(@PathVariable UUID id) {
        return service.rejeitar(id);
    }

    @PostMapping("/{id}/voltar")
    public EvolucaoService.Detalhe voltar(@PathVariable UUID id) {
        return service.voltar(id);
    }

    @PostMapping("/hml/entrar")
    public Map<String, String> entrarHml(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("url", service.entrarHml(jwt.getSubject()));
    }
}
