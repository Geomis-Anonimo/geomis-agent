package com.geomis.lembretes;

import com.geomis.common.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.List;

/** Mesmas rotas e corpo da API antiga, agora em /api/lembretes do Geomis. */
@RestController
@RequestMapping("/api/lembretes")
public class LembreteController {

    public record RecorrenciaDto(String tipo, String dataHora, String hora, String diaSemana, Integer diaMes) {
        Recorrencia toDomain() {
            try {
                return new Recorrencia(tipo == null ? null : tipo.toUpperCase(),
                        dataHora == null || dataHora.isBlank() ? null : LocalDateTime.parse(dataHora),
                        hora == null || hora.isBlank() ? null : LocalTime.parse(hora),
                        diaSemana == null || diaSemana.isBlank() ? null : DayOfWeek.valueOf(diaSemana.toUpperCase()),
                        diaMes);
            } catch (DateTimeException | IllegalArgumentException e) {
                throw new BusinessException("Recorrência com data, hora ou dia inválido.");
            }
        }

        static RecorrenciaDto of(Recorrencia r) {
            return new RecorrenciaDto(r.tipo(), r.dataHora() == null ? null : r.dataHora().toString(),
                    r.hora() == null ? null : r.hora().toString(), r.diaSemana() == null ? null : r.diaSemana().name(), r.diaMes());
        }
    }

    public record ParticipanteDto(String nome, String detalhe) {}

    public record LembreteRequest(String titulo, String descricao, String mensagem, @NotNull RecorrenciaDto recorrencia,
                                  Integer antecedenciaMin, String contextoMd, List<ParticipanteDto> participantes) {
        LembreteService.Input toInput() {
            return new LembreteService.Input(titulo, descricao, mensagem, recorrencia.toDomain(), antecedenciaMin, contextoMd,
                    participantes == null ? List.of() : participantes.stream().map(p -> new Aviso.Participante(p.nome(), p.detalhe())).toList());
        }
    }

    public record LembreteResponse(Long id, String titulo, String descricao, String mensagem, RecorrenciaDto recorrencia,
                                   String recorrenciaTexto, int antecedenciaMin, String contextoMd,
                                   List<ParticipanteDto> participantes, OffsetDateTime proximaOcorrencia,
                                   OffsetDateTime proximoDisparo, boolean ativo, OffsetDateTime criadoEm) {
        static LembreteResponse of(Lembrete l) {
            Recorrencia r = l.recorrencia();
            return new LembreteResponse(l.getId(), l.getTitulo(), l.getDescricao(), l.getMensagem(), RecorrenciaDto.of(r),
                    r.descrever(), l.getAntecedenciaMin(), l.getContextoMd(),
                    LembreteService.participantes(l.getParticipantesJson()).stream().map(p -> new ParticipanteDto(p.nome(), p.detalhe())).toList(),
                    l.getProximaOcorrencia(), l.getProximoDisparo(), l.isAtivo(), l.getCriadoEm());
        }
    }

    public record AtivoRequest(@NotNull Boolean ativo) {}
    public record TesteResponse(boolean enviado) {}

    private final LembreteService service;

    public LembreteController(LembreteService service) {
        this.service = service;
    }

    @GetMapping
    public List<LembreteResponse> listar(@RequestParam(required = false) Boolean ativo) {
        return service.listar(ativo).stream().map(LembreteResponse::of).toList();
    }

    @GetMapping("/{id}")
    public LembreteResponse get(@PathVariable long id) {
        return LembreteResponse.of(service.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LembreteResponse criar(@Valid @RequestBody LembreteRequest r) {
        return LembreteResponse.of(service.criar(r.toInput()));
    }

    @PutMapping("/{id}")
    public LembreteResponse atualizar(@PathVariable long id, @Valid @RequestBody LembreteRequest r) {
        return LembreteResponse.of(service.atualizar(id, r.toInput()));
    }

    @PutMapping("/{id}/ativo")
    public LembreteResponse ativo(@PathVariable long id, @Valid @RequestBody AtivoRequest r) {
        return LembreteResponse.of(service.ativar(id, r.ativo()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remover(@PathVariable long id) {
        service.remover(id);
    }

    @PostMapping("/{id}/testar")
    public TesteResponse testar(@PathVariable long id) {
        return new TesteResponse(service.testar(id));
    }
}
