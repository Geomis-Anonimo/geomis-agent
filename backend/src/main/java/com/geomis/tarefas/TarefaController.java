package com.geomis.tarefas;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Mesmas rotas da API antiga: /api/squads, /api/projetos, /api/tarefas. */
@RestController
@RequestMapping("/api")
public class TarefaController {

    public record SquadDto(Long id, String slug, String nome, int ordem, boolean arquivado, Map<String, Long> contagem) {}
    public record ProjetoDto(Long id, Long squadId, String slug, String nome, String descricao, String contextoMd,
                             boolean arquivado, Map<String, Long> contagem) {}
    public record TarefaDto(Long id, Long squadId, String squadSlug, Long projetoId, String projetoSlug, String projetoNome,
                            String titulo, String descricao, String status, String prioridade, List<String> tags, String link,
                            String motivoBloqueio, int ordem, OffsetDateTime criadaEm, OffsetDateTime atualizadaEm,
                            OffsetDateTime concluidaEm) {}
    public record MoverRequest(@NotBlank String status, Long antesDeId, String motivoBloqueio) {}

    private final TarefaService service;

    public TarefaController(TarefaService service) {
        this.service = service;
    }

    @GetMapping("/squads")
    public List<SquadDto> squads(@RequestParam(defaultValue = "false") boolean incluirArquivados) {
        var cont = service.contagemPorSquad();
        return service.listarSquads(incluirArquivados).stream().map(s -> new SquadDto(s.getId(), s.getSlug(), s.getNome(),
                s.getOrdem(), s.isArquivado(), cont.getOrDefault(s.getId(), Map.of()))).toList();
    }

    @PostMapping("/squads")
    @ResponseStatus(HttpStatus.CREATED)
    public SquadDto criarSquad(@RequestBody TarefaService.SquadInput in) {
        Squad s = service.salvarSquad(null, in);
        return new SquadDto(s.getId(), s.getSlug(), s.getNome(), s.getOrdem(), s.isArquivado(), Map.of());
    }

    @PutMapping("/squads/{id}")
    public SquadDto editarSquad(@PathVariable long id, @RequestBody TarefaService.SquadInput in) {
        Squad s = service.salvarSquad(id, in);
        return new SquadDto(s.getId(), s.getSlug(), s.getNome(), s.getOrdem(), s.isArquivado(),
                service.contagemPorSquad().getOrDefault(id, Map.of()));
    }

    @DeleteMapping("/squads/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removerSquad(@PathVariable long id) {
        service.removerSquad(id);
    }

    @GetMapping("/projetos")
    public List<ProjetoDto> projetos(@RequestParam(required = false) Long squadId,
                                     @RequestParam(defaultValue = "false") boolean incluirArquivados) {
        var cont = service.contagemPorProjeto();
        return service.listarProjetos(squadId, incluirArquivados).stream().map(p -> projetoDto(p, cont.getOrDefault(p.getId(), Map.of()))).toList();
    }

    @PostMapping("/projetos")
    @ResponseStatus(HttpStatus.CREATED)
    public ProjetoDto criarProjeto(@RequestBody TarefaService.ProjetoInput in) {
        return projetoDto(service.salvarProjeto(null, in), Map.of());
    }

    @PutMapping("/projetos/{id}")
    public ProjetoDto editarProjeto(@PathVariable long id, @RequestBody TarefaService.ProjetoInput in) {
        return projetoDto(service.salvarProjeto(id, in), service.contagemPorProjeto().getOrDefault(id, Map.of()));
    }

    @DeleteMapping("/projetos/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removerProjeto(@PathVariable long id) {
        service.removerProjeto(id);
    }

    @GetMapping("/tarefas")
    public List<TarefaDto> tarefas(@RequestParam(required = false) Long squadId, @RequestParam(required = false) Long projetoId,
                                   @RequestParam(required = false) List<String> status, @RequestParam(required = false) String prioridade,
                                   @RequestParam(required = false) String tag, @RequestParam(required = false) String busca,
                                   @RequestParam(required = false) OffsetDateTime concluidasDesde) {
        return service.listarTarefas(new TarefaService.Filtro(squadId, projetoId, status, prioridade, tag, busca, concluidasDesde))
                .stream().map(this::dto).toList();
    }

    @GetMapping("/tarefas/{id}")
    public TarefaDto tarefa(@PathVariable long id) {
        return dto(service.get(id));
    }

    @PostMapping("/tarefas")
    @ResponseStatus(HttpStatus.CREATED)
    public TarefaDto criar(@RequestBody TarefaService.TarefaInput in) {
        return dto(service.criar(in));
    }

    @PutMapping("/tarefas/{id}")
    public TarefaDto atualizar(@PathVariable long id, @RequestBody TarefaService.TarefaInput in) {
        return dto(service.atualizar(id, in));
    }

    @PostMapping("/tarefas/{id}/mover")
    public TarefaDto mover(@PathVariable long id, @Valid @RequestBody MoverRequest r) {
        return dto(service.mover(id, r.status(), r.antesDeId(), r.motivoBloqueio()));
    }

    @DeleteMapping("/tarefas/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remover(@PathVariable long id) {
        service.remover(id);
    }

    TarefaDto dto(Tarefa t) {
        var s = service.squadOpt(t.getSquadId());
        var p = service.projetoOpt(t.getProjetoId());
        return new TarefaDto(t.getId(), t.getSquadId(), s.map(Squad::getSlug).orElse(null), t.getProjetoId(),
                p.map(Projeto::getSlug).orElse(null), p.map(Projeto::getNome).orElse(null), t.getTitulo(), t.getDescricao(),
                t.getStatus(), t.getPrioridade(), t.getTags(), t.getLink(), t.getMotivoBloqueio(), t.getOrdem(),
                t.getCriadaEm(), t.getAtualizadaEm(), t.getConcluidaEm());
    }

    private static ProjetoDto projetoDto(Projeto p, Map<String, Long> cont) {
        return new ProjetoDto(p.getId(), p.getSquadId(), p.getSlug(), p.getNome(), p.getDescricao(), p.getContextoMd(),
                p.isArquivado(), cont);
    }
}
