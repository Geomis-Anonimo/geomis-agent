package com.geomis.monitor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api")
public class MonitorController {

    public record CreateRequest(@NotNull Boolean isGroup, @NotBlank String target,
                                List<String> keywords, @NotNull Boolean notifyMention) {}

    public record RuleDto(Long id, String chatJid, String chatName, boolean isGroup,
                          List<String> keywords, boolean notifyMention, OffsetDateTime createdAt) {
        static RuleDto of(MonitorRule r) {
            return new RuleDto(r.getId(), r.getChatJid(), r.getChatName(), r.isGroup(),
                    r.getKeywords(), r.isNotifyMention(), r.getCreatedAt());
        }
    }

    public record AlertDto(Long id, Long ruleId, String chatName, String sender,
                           String excerpt, String reason, OffsetDateTime createdAt) {
        static AlertDto of(MonitorAlert a) {
            return new AlertDto(a.getId(), a.getRule().getId(), a.getRule().getChatName(),
                    a.getSender(), a.getExcerpt(), a.getReason(), a.getCreatedAt());
        }
    }

    private final MonitorRuleService service;

    public MonitorController(MonitorRuleService service) {
        this.service = service;
    }

    @GetMapping("/monitor-rules")
    public List<RuleDto> list() {
        return service.listActive().stream().map(RuleDto::of).toList();
    }

    @PostMapping("/monitor-rules")
    @ResponseStatus(HttpStatus.CREATED)
    public RuleDto create(@Valid @RequestBody CreateRequest req) {
        List<String> kws = req.keywords() == null ? List.of() : req.keywords();
        return RuleDto.of(service.create(new MonitorRuleInput(req.isGroup(), req.target(), kws, req.notifyMention())));
    }

    @DeleteMapping("/monitor-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable long id) {
        service.remove(id);
    }

    @GetMapping("/alerts")
    public List<AlertDto> alerts(@RequestParam(defaultValue = "50") int limit) {
        return service.recentAlerts(limit).stream().map(AlertDto::of).toList();
    }
}
