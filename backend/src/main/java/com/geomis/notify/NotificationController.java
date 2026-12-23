package com.geomis.notify;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    public record RuleDto(String event, String channel, boolean enabled) {}
    public record SettingsDto(List<RuleDto> rules, String discordHint, boolean whatsappReady, int pushDevices) {}
    public record RuleRequest(@NotBlank String event, @NotBlank String channel, @NotNull Boolean enabled) {}
    public record DiscordRequest(@Size(max = 300) String url) {}
    public record TestRequest(@NotBlank String channel) {}
    public record SubscribeRequest(@NotBlank @Size(max = 1000) String endpoint, @NotBlank @Size(max = 200) String p256dh,
                                   @NotBlank @Size(max = 100) String auth, @Size(max = 120) String label) {}
    public record UnsubscribeRequest(@NotBlank @Size(max = 1000) String endpoint) {}
    public record DeviceDto(Long id, String label, String service, OffsetDateTime createdAt) {}
    public record KeyDto(String publicKey) {}
    public record ResultDto(boolean ok) {}
    public record ItemDto(Long id, String event, String title, String body, String url, OffsetDateTime createdAt, boolean read) {}
    public record InboxDto(long naoLidas, List<ItemDto> itens) {}

    private final NotificationService service;
    private final com.geomis.settings.SettingsService settings;
    private final CaixaNotificacoes caixa;

    public NotificationController(NotificationService service, com.geomis.settings.SettingsService settings,
                                  CaixaNotificacoes caixa) {
        this.caixa = caixa;
        this.service = service;
        this.settings = settings;
    }

    // ---------- sininho ----------

    @GetMapping("/inbox")
    public InboxDto inbox() {
        List<ItemDto> itens = caixa.listar().stream().map(i -> new ItemDto(i.getId(), i.getEvent(), i.getTitle(), i.getBody(),
                i.getUrl(), i.getCreatedAt(), i.getReadAt() != null)).toList();
        return new InboxDto(itens.stream().filter(i -> !i.read()).count(), itens);
    }

    @PostMapping("/inbox/{id}/lida")
    public InboxDto lida(@PathVariable long id) {
        caixa.marcarLida(id);
        return inbox();
    }

    @PostMapping("/inbox/lidas")
    public InboxDto lidas() {
        caixa.marcarTodasLidas();
        return inbox();
    }

    @DeleteMapping("/inbox")
    public InboxDto limpar() {
        caixa.limpar();
        return inbox();
    }

    @GetMapping
    public SettingsDto get() {
        return new SettingsDto(service.rules().stream().map(r -> new RuleDto(r.getEvent(), r.getChannel(), r.isEnabled())).toList(),
                service.discordHint().orElse(null), settings.agentGroupJid().isPresent(), service.devices().size());
    }

    @PutMapping("/rules")
    public SettingsDto rule(@Valid @RequestBody RuleRequest r) {
        try {
            service.setRule(r.event(), r.channel(), r.enabled());
        } catch (IllegalArgumentException e) {
            throw new com.geomis.common.BusinessException("Evento ou canal inválido.");
        }
        return get();
    }

    @PutMapping("/discord")
    public SettingsDto discord(@Valid @RequestBody DiscordRequest r) {
        service.setDiscord(r.url());
        return get();
    }

    @PostMapping("/test")
    public ResultDto test(@Valid @RequestBody TestRequest r) {
        NotificationService.Channel ch;
        try {
            ch = NotificationService.Channel.valueOf(r.channel());
        } catch (IllegalArgumentException e) {
            throw new com.geomis.common.BusinessException("Canal inválido.");
        }
        return new ResultDto(service.sendTo(ch, new NotificationService.Notice(NotificationService.Event.LEMBRETE,
                "🔔 Teste do Geomis", "Se você está vendo isto, o canal " + ch.name().toLowerCase() + " funciona.", "/")));
    }

    @GetMapping("/push/key")
    public KeyDto key() {
        return new KeyDto(service.vapid().publicKey());
    }

    @PostMapping("/push/subscribe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(@Valid @RequestBody SubscribeRequest r) {
        service.subscribe(r.endpoint(), r.p256dh(), r.auth(), r.label());
    }

    @PostMapping("/push/unsubscribe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@Valid @RequestBody UnsubscribeRequest r) {
        service.unsubscribe(r.endpoint());
    }

    @GetMapping("/push/devices")
    public List<DeviceDto> devices() {
        return service.devices().stream().map(d -> new DeviceDto(d.getId(), d.getLabel(),
                java.net.URI.create(d.getEndpoint()).getHost(), d.getCreatedAt())).toList();
    }

    @DeleteMapping("/push/devices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeDevice(@PathVariable long id) {
        service.removeDevice(id);
    }
}
