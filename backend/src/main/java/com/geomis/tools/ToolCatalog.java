package com.geomis.tools;

import com.geomis.usuarios.Atual;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Catálogo de ferramentas (skills internas + MCPs), permissões e registro de uso. */
@Service
public class ToolCatalog {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ToolCatalog.class);
    public static final String CHANNEL_WEB = "web";
    public static final String CHANNEL_WHATSAPP = "whatsapp";

    /** O que vai para o agente: só nome, descrição e esquema. Nunca URL ou credencial. */
    public record ToolSpec(String name, String description, Map<String, Object> inputSchema) {}

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final ToolPermissionRepository permissions;
    private final ToolEventRepository events;
    private final Map<String, InternalSkill> skills;
    private final TransactionTemplate tx;

    public ToolCatalog(ToolPermissionRepository permissions, ToolEventRepository events, List<InternalSkill> skills,
                       TransactionTemplate tx) {
        this.tx = tx;
        this.permissions = permissions;
        this.events = events;
        this.skills = skills.stream().collect(Collectors.toUnmodifiableMap(InternalSkill::key, Function.identity()));
    }

    public static String channelOf(String conversationId) {
        return conversationId != null && conversationId.startsWith("web:") ? CHANNEL_WEB : CHANNEL_WHATSAPP;
    }

    /** Ao subir: atualiza as skills internas de cada usuário que já tem permissões (skill nova ou removida). */
    @EventListener(ApplicationReadyEvent.class)
    public void syncInternalSkills() {
        for (String owner : Atual.sistema(permissions::owners)) {
            try {
                Atual.como(owner, () -> tx.executeWithoutResult(s -> ensureSkills()));
            } catch (Exception e) {
                log.warn("Skills internas de um usuário não sincronizadas: {}", e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Garante, para o usuário atual, uma linha de permissão para cada skill interna e remove as que deixaram
     * de existir. Usuário novo ganha as permissões padrão aqui, na primeira vez que abre ferramentas ou conversa.
     */
    void ensureSkills() {
        Map<String, ToolPermission> existing = permissions.findByServerIsNull().stream()
                .collect(Collectors.toMap(ToolPermission::getToolKey, Function.identity()));
        if (existing.keySet().equals(skills.keySet())) {
            boolean same = skills.values().stream().allMatch(s -> {
                ToolPermission p = existing.get(s.key());
                return java.util.Objects.equals(p.getDescription(), ToolPolicy.summarize(s.description(), 1000))
                        && java.util.Objects.equals(p.getInputSchema(), MiniJson.stringify(s.inputSchema()));
            });
            if (same) return;
        }
        for (InternalSkill s : skills.values()) {
            ToolPermission p = existing.remove(s.key());
            if (p == null) {
                p = new ToolPermission(s.key(), null, s.name(), s.defaultPermission(), s.destructive());
            }
            p.describe(s.description(), MiniJson.stringify(s.inputSchema()));
            permissions.save(p);
        }
        permissions.deleteAll(existing.values());
    }

    public Optional<InternalSkill> skill(String key) {
        return Optional.ofNullable(skills.get(key));
    }

    /** Ferramentas oferecidas ao modelo neste canal. As bloqueadas nem aparecem. */
    @Transactional
    public List<ToolSpec> toolsFor(String channel) {
        ensureSkills();
        List<ToolSpec> out = new ArrayList<>();
        for (ToolPermission p : permissions.findAllByOrderByToolKeyAsc()) {
            if (ToolPolicy.DENY.equals(p.getPermission())) continue;
            if (p.isInternal()) {
                if (!skills.containsKey(p.getToolKey())) continue;
            } else {
                McpServer s = p.getServer();
                if (!s.enabledFor(channel) || !"ok".equals(s.getStatus())) continue;
            }
            String desc = (p.getDescription() == null ? "" : p.getDescription())
                    + (ToolPolicy.ASK.equals(p.getPermission()) ? " (exige aprovação do dono)" : "");
            out.add(new ToolSpec(p.getToolKey(), desc, schema(p.getInputSchema())));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<ToolPermission> permission(String key) {
        return permissions.findByToolKey(key).map(p -> {
            if (p.getServer() != null) p.getServer().getSlug(); // carrega antes de sair da transação
            return p;
        });
    }

    @Transactional
    public List<ToolPermission> all() {
        ensureSkills();
        return permissions.findAllByOrderByToolKeyAsc();
    }

    @Transactional
    public ToolPermission setPermission(String key, String permission) {
        if (!ToolPolicy.validPermission(permission)) throw new IllegalArgumentException("Permissão inválida");
        ToolPermission p = permissions.findByToolKey(key)
                .orElseThrow(() -> new com.geomis.common.BusinessException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Ferramenta não encontrada."));
        p.setPermission(permission);
        return p;
    }

    @Transactional
    public void record(String conversationId, String toolKey, String args, String result, String status,
                       String provider, String model) {
        events.save(new ToolEvent(conversationId, toolKey, args, result, status, provider, model));
    }

    public List<ToolEvent> recentEvents(int limit) {
        return events.findAllByOrderByCreatedAtDesc(PageRequest.of(0, Math.min(Math.max(limit, 1), 200)));
    }

    /**
     * "Estado de trabalho": o que o agente já fez nesta conversa com ferramentas.
     * Vai junto com o histórico, então trocar de Claude para OpenAI não perde o fio
     * ("já criei o frame X no canvas Y").
     */
    @Transactional(readOnly = true)
    public String workState(String conversationId, OffsetDateTime since) {
        List<ToolEvent> recent = events.findByConversationIdAndCreatedAtAfterOrderByCreatedAtDesc(
                conversationId, since, PageRequest.of(0, 15));
        if (recent.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = recent.size() - 1; i >= 0; i--) {
            ToolEvent e = recent.get(i);
            sb.append("- ").append(e.getCreatedAt().atZoneSameInstant(ZoneId.of("America/Sao_Paulo")).format(HHMM))
              .append(' ').append(e.getToolKey()).append(" [").append(e.getStatus()).append(']');
            if (e.getArgsSummary() != null && !e.getArgsSummary().isBlank()) sb.append(" args=").append(e.getArgsSummary());
            if (e.getResultSummary() != null && !e.getResultSummary().isBlank()) sb.append(" -> ").append(e.getResultSummary());
            sb.append('\n');
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> schema(String json) {
        try {
            Object o = MiniJson.parse(json);
            if (o instanceof Map<?, ?> m && "object".equals(m.get("type"))) return (Map<String, Object>) m;
        } catch (IllegalArgumentException ignored) {
            // esquema estragado: cai no padrão
        }
        return Map.of("type", "object");
    }
}
