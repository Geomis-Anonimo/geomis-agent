package com.geomis.whatsapp;

import com.geomis.settings.SettingsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/whatsapp")
public class WhatsAppController {

    public record StatusDto(String state, String agentGroupJid, String agentGroupName) {}
    public record AgentGroupRequest(@NotBlank String jid, String name) {}

    private final EvolutionClient evolution;
    private final SettingsService settings;

    public WhatsAppController(EvolutionClient evolution, SettingsService settings) {
        this.evolution = evolution;
        this.settings = settings;
    }

    @GetMapping("/status")
    public StatusDto status() {
        return new StatusDto(
                evolution.connectionState(),
                settings.agentGroupJid().orElse(null),
                settings.agentGroupName().orElse(null));
    }

    /** Cria a instância se preciso, configura o webhook e devolve o QR Code. */
    @PostMapping("/connect")
    public EvolutionClient.QrCode connect() {
        return evolution.connect();
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout() {
        evolution.logout();
    }

    @GetMapping("/groups")
    public List<EvolutionClient.Group> groups() {
        return evolution.fetchGroups();
    }

    @PutMapping("/agent-group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setAgentGroup(@Valid @RequestBody AgentGroupRequest req) {
        settings.setAgentGroup(req.jid(), req.name());
    }
}
