package com.geomis.agent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Chat do painel. Cada dono tem várias conversas ("web:<uuid>"), listadas nos Recentes;
 * o painel identifica a conversa pelo uuid. Sem conversa informada, vale a mais recente.
 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private static final String UUID_RE = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";

    public record ModelDto(String alias, String provider, String model, String label) {}
    public record CurrentDto(String alias, String provider, String model, String fallback) {}
    public record SetModelRequest(@NotBlank @Size(max = 80) String model) {}

    public record PaneContext(@Size(max = 120) String title, @Size(max = 6000) String text) {}
    public record ChatRequest(@NotBlank @Size(max = 8000) String text,
                              @Size(max = 8) List<@Valid PaneContext> context,
                              @Pattern(regexp = UUID_RE) String conversation) {}
    public record ChatResponse(String reply, String conversation) {}
    public record MessageDto(Long id, String role, String content, String provider, String model, OffsetDateTime createdAt) {}
    public record ConversationDto(String id, String title, String model, OffsetDateTime createdAt, OffsetDateTime lastMessageAt) {}

    private final ConversationService conversations;
    private final AgentClient agent;

    public AgentController(ConversationService conversations, AgentClient agent) {
        this.conversations = conversations;
        this.agent = agent;
    }

    // ---------- conversas (Recentes) ----------

    @GetMapping("/conversations")
    public List<ConversationDto> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "40") int limit) {
        return conversations.webRecent(owner(jwt), limit).stream().map(AgentController::dto).toList();
    }

    /** Conversa nova (reaproveita uma vazia). Só entra nos Recentes depois da 1ª mensagem. */
    @PostMapping("/conversations")
    public ConversationDto create(@AuthenticationPrincipal Jwt jwt) {
        return dto(conversations.webCreate(owner(jwt)));
    }

    @GetMapping("/conversations/current")
    public ConversationDto current(@AuthenticationPrincipal Jwt jwt) {
        return dto(conversations.webCurrent(owner(jwt)));
    }

    @GetMapping("/conversations/{id}")
    public ConversationDto get(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return dto(conversations.webOwned(owner(jwt), id));
    }

    @GetMapping("/conversations/{id}/messages")
    public List<MessageDto> messages(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                     @RequestParam(defaultValue = "100") int limit) {
        AgentConversation c = conversations.webOwned(owner(jwt), id);
        return conversations.recent(c.getConversationId(), limit).stream()
                .map(m -> new MessageDto(m.getId(), m.getRole(), m.getContent(), m.getProvider(), m.getModel(), m.getCreatedAt()))
                .toList();
    }

    @DeleteMapping("/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        conversations.webDelete(owner(jwt), id);
    }

    @GetMapping("/conversations/{id}/model")
    public CurrentDto model(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return modelDto(conversations.webOwned(owner(jwt), id));
    }

    @PutMapping("/conversations/{id}/model")
    public CurrentDto setModel(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                               @Valid @RequestBody SetModelRequest req) {
        AgentConversation c = conversations.webOwned(owner(jwt), id);
        return modelDto(conversations.setModel(c.getConversationId(), req.model()));
    }

    /** Tela de Configurações: modelo da conversa atual. Conversas novas herdam o da última usada. */
    @GetMapping("/model")
    public CurrentDto currentModel(@AuthenticationPrincipal Jwt jwt) {
        return modelDto(conversations.webCurrent(owner(jwt)));
    }

    @PutMapping("/model")
    public CurrentDto setCurrentModel(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SetModelRequest req) {
        return modelDto(conversations.setModel(conversations.webCurrent(owner(jwt)).getConversationId(), req.model()));
    }

    // ---------- chat ----------

    /** Os painéis abertos entram como contexto (máx. 8, 6.000 caracteres cada). */
    @PostMapping("/chat")
    public ChatResponse chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequest req) {
        AgentConversation c = req.conversation() == null
                ? conversations.webCurrent(owner(jwt))
                : conversations.webOwned(owner(jwt), req.conversation());
        StringBuilder ctx = new StringBuilder();
        if (req.context() != null) {
            for (PaneContext p : req.context()) {
                if (p == null || p.text() == null || p.text().isBlank()) continue;
                ctx.append("### ").append(p.title() == null ? "Painel" : p.title().replaceAll("[\\r\\n]", " ")).append('\n')
                   .append(p.text()).append("\n\n");
            }
        }
        return new ChatResponse(agent.chat(c.getConversationId(), req.text(), ctx.toString()), c.publicId());
    }

    @GetMapping("/models")
    public List<ModelDto> models() {
        return ModelCatalog.all().values().stream()
                .map(c -> new ModelDto(c.alias(), c.provider(), c.model(), c.label()))
                .toList();
    }

    private CurrentDto modelDto(AgentConversation c) {
        return new CurrentDto(c.getModelAlias(), c.getProvider(), c.getModel(),
                conversations.fallback().map(ModelCatalog.Choice::alias).orElse(null));
    }

    private static ConversationDto dto(AgentConversation c) {
        return new ConversationDto(c.publicId(), c.getTitle(), c.getModelAlias(), c.getCreatedAt(), c.getLastMessageAt());
    }

    private static String owner(Jwt jwt) {
        return jwt.getSubject();
    }
}
