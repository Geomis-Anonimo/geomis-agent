package com.geomis.agent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Seletor de modelo do chat no painel. A conversa do painel é "web:<e-mail>". */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    public record ModelDto(String alias, String provider, String model, String label) {}
    public record CurrentDto(String alias, String provider, String model, String fallback) {}
    public record SetModelRequest(@NotBlank @Size(max = 80) String model) {}

    public record PaneContext(@Size(max = 120) String title, @Size(max = 6000) String text) {}
    public record ChatRequest(@NotBlank @Size(max = 8000) String text, @Size(max = 8) java.util.List<@jakarta.validation.Valid PaneContext> context) {}
    public record ChatResponse(String reply) {}
    public record MessageDto(Long id, String role, String content, String provider, String model, java.time.OffsetDateTime createdAt) {}

    private final ConversationService conversations;
    private final AgentClient agent;

    public AgentController(ConversationService conversations, AgentClient agent) {
        this.conversations = conversations;
        this.agent = agent;
    }

    /** Chat do painel. Os painéis abertos entram como contexto (máx. 8, 6.000 caracteres cada). */
    @PostMapping("/chat")
    public ChatResponse chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequest req) {
        StringBuilder ctx = new StringBuilder();
        if (req.context() != null) {
            for (PaneContext p : req.context()) {
                if (p == null || p.text() == null || p.text().isBlank()) continue;
                ctx.append("### ").append(p.title() == null ? "Painel" : p.title().replaceAll("[\\r\\n]", " ")).append('\n')
                   .append(p.text()).append("\n\n");
            }
        }
        return new ChatResponse(agent.chat(webConversation(jwt), req.text(), ctx.toString()));
    }

    @GetMapping("/messages")
    public java.util.List<MessageDto> messages(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "50") int limit) {
        return conversations.recent(webConversation(jwt), limit).stream()
                .map(m -> new MessageDto(m.getId(), m.getRole(), m.getContent(), m.getProvider(), m.getModel(), m.getCreatedAt()))
                .toList();
    }

    @PostMapping("/reset")
    public void reset(@AuthenticationPrincipal Jwt jwt) {
        conversations.resetContext(webConversation(jwt));
    }

    @GetMapping("/models")
    public List<ModelDto> models() {
        return ModelCatalog.all().values().stream()
                .map(c -> new ModelDto(c.alias(), c.provider(), c.model(), c.label()))
                .toList();
    }

    @GetMapping("/model")
    public CurrentDto current(@AuthenticationPrincipal Jwt jwt) {
        return dto(conversations.getOrCreate(webConversation(jwt)));
    }

    @PutMapping("/model")
    public CurrentDto set(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SetModelRequest req) {
        return dto(conversations.setModel(webConversation(jwt), req.model()));
    }

    private CurrentDto dto(AgentConversation c) {
        return new CurrentDto(c.getModelAlias(), c.getProvider(), c.getModel(),
                conversations.fallback().map(ModelCatalog.Choice::alias).orElse(null));
    }

    private static String webConversation(Jwt jwt) {
        return "web:" + jwt.getSubject();
    }
}
