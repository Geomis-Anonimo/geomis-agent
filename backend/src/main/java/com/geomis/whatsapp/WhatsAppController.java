package com.geomis.whatsapp;

import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import com.geomis.monitor.MentionNumbers;
import com.geomis.settings.SettingsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/whatsapp")
public class WhatsAppController {

    /** agentGroupShared: o grupo do agente tem outras pessoas (o agente não lê nem responde nele). */
    /** available: o usuário pode conectar um número (admin, ou WhatsApp para usuários ligado). */
    public record StatusDto(String state, String agentGroupJid, String agentGroupName, boolean agentGroupShared,
                            boolean available) {}
    public record AgentGroupRequest(@NotBlank String jid, String name) {}
    public record MentionNumbersDto(@NotNull @Size(max = 20) List<@Size(max = 30) String> numbers) {}

    private final EvolutionClient evolution;
    private final SettingsService settings;
    private final SendPolicy policy;
    private final GroupDirectory groups;
    private final Instancias instancias;
    private final UsuarioService usuarios;

    public WhatsAppController(EvolutionClient evolution, SettingsService settings, SendPolicy policy,
                              GroupDirectory groups, Instancias instancias, UsuarioService usuarios) {
        this.instancias = instancias;
        this.usuarios = usuarios;
        this.policy = policy;
        this.groups = groups;
        this.evolution = evolution;
        this.settings = settings;
    }

    @GetMapping("/status")
    public StatusDto status() {
        return new StatusDto(
                evolution.connectionState(),
                settings.agentGroupJid().orElse(null),
                settings.agentGroupName().orElse(null),
                policy.agentGroupIsShared(),
                instancias.doAtual().isPresent() || usuarios.isAdmin(Atual.email()) || instancias.usuariosLigado());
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
        return groups.list(); // do banco do Geomis, sem esperar a Evolution
    }

    /** WhatsApp → Menções: números que contam como "me mencionaram" nos monitoramentos. */
    @GetMapping("/mention-numbers")
    public MentionNumbersDto mentionNumbers() {
        return new MentionNumbersDto(settings.mentionNumbers());
    }

    @PutMapping("/mention-numbers")
    public MentionNumbersDto setMentionNumbers(@Valid @RequestBody MentionNumbersDto req) {
        settings.setMentionNumbers(MentionNumbers.normalize(req.numbers()));
        return mentionNumbers();
    }

    @PutMapping("/agent-group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setAgentGroup(@Valid @RequestBody AgentGroupRequest req) {
        policy.requirePrivateGroup(req.jid()); // grupo com outras pessoas nunca vira grupo do agente
        settings.setAgentGroup(req.jid(), req.name());
    }
}
