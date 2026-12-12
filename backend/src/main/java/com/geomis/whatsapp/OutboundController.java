package com.geomis.whatsapp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

/** Configurações → Agente no WhatsApp: conversas em que o agente pode escrever e mensagens agendadas. */
@RestController
@RequestMapping("/api/whatsapp")
public class OutboundController {

    public record TargetDto(Long id, String chatJid, String chatName, boolean isGroup, OffsetDateTime createdAt) {
        static TargetDto of(WriteTarget t) {
            return new TargetDto(t.getId(), t.getChatJid(), t.getChatName(), t.isGroup(), t.getCreatedAt());
        }
    }

    /** Grupo: value = JID da lista de grupos. Contato: value = número com DDI e DDD; label opcional. */
    public record AddTargetRequest(@NotNull Boolean isGroup, @NotBlank @Size(max = 120) String value,
                                   @Size(max = 120) String label) {}

    public record ScheduledDto(Long id, String chatName, String text, OffsetDateTime sendAt, String status,
                               String error, OffsetDateTime sentAt) {
        static ScheduledDto of(ScheduledMessage m) {
            return new ScheduledDto(m.getId(), m.getChatName(), m.getText(), m.getSendAt(), m.getStatus(), m.getError(), m.getSentAt());
        }
    }

    private final OutboundService service;

    public OutboundController(OutboundService service) {
        this.service = service;
    }

    @GetMapping("/write-targets")
    public List<TargetDto> targets() {
        return service.targets().stream().map(TargetDto::of).toList();
    }

    @PostMapping("/write-targets")
    @ResponseStatus(HttpStatus.CREATED)
    public TargetDto add(@Valid @RequestBody AddTargetRequest req) {
        return TargetDto.of(service.addTarget(req.isGroup(), req.value(), req.label()));
    }

    @DeleteMapping("/write-targets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable long id) {
        service.removeTarget(id);
    }

    /** Pendentes primeiro (por horário), depois os últimos já resolvidos. */
    @GetMapping("/scheduled")
    public List<ScheduledDto> scheduled(@RequestParam(defaultValue = "20") int limit) {
        List<ScheduledMessage> pending = service.pending();
        List<ScheduledMessage> done = service.recent(limit).stream().filter(m -> !m.isPending()).toList();
        return java.util.stream.Stream.concat(pending.stream(), done.stream()).map(ScheduledDto::of).toList();
    }

    @PostMapping("/scheduled/{id}/cancel")
    public ScheduledDto cancel(@PathVariable long id) {
        return ScheduledDto.of(service.cancel(id));
    }
}
