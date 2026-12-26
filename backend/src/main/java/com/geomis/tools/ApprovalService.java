package com.geomis.tools;

import com.geomis.agent.ConversationService;
import com.geomis.common.BusinessException;
import com.geomis.notify.NotificationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Aprovações de "Perguntar antes". O pedido vai para o grupo do agente no WhatsApp e aparece no painel.
 * Vale por 10 minutos; depois expira sozinho e nada é executado.
 */
@Service
public class ApprovalService {
    public static final Duration TTL = Duration.ofMinutes(10);

    private final ToolApprovalRepository approvals;
    private final ToolCatalog catalog;
    private final NotificationService notifications;
    private final ConversationService conversations;
    private final ObjectProvider<ToolGateway> gateway; // evita ciclo: o gateway cria aprovações
    private final TransactionTemplate tx;

    public ApprovalService(ToolApprovalRepository approvals, ToolCatalog catalog, NotificationService notifications,
                           ConversationService conversations, ObjectProvider<ToolGateway> gateway,
                           TransactionTemplate tx) {
        this.approvals = approvals;
        this.catalog = catalog;
        this.notifications = notifications;
        this.conversations = conversations;
        this.gateway = gateway;
        this.tx = tx;
    }

    public ToolApproval request(String conversationId, ToolPermission perm, String argsJson, String provider, String model) {
        return request(conversationId, perm, argsJson, provider, model, null);
    }

    /** elicitation: mensagem de confirmação que o servidor MCP pediu (ou null). */
    public ToolApproval request(String conversationId, ToolPermission perm, String argsJson, String provider, String model,
                                String elicitation) {
        ToolApproval a = approvals.save(new ToolApproval(conversationId, perm.getToolKey(), argsJson,
                OffsetDateTime.now().plus(TTL)));
        catalog.record(conversationId, perm.getToolKey(), argsJson, "aguardando aprovação #" + a.getId(),
                "pending", provider, model);
        String title = "🔐 Aprovação #" + a.getId();
        notifications.notifyAsync(new NotificationService.Notice(NotificationService.Event.APROVACAO, title,
                title + "\n"
                + "Ferramenta: " + perm.getToolKey() + (perm.isDestructive() ? " ⚠️ pode apagar/alterar dados" : "") + "\n"
                + resumo(perm.getToolKey(), argsJson)
                + "Dados: " + ToolPolicy.summarize(argsJson, 400) + "\n"
                + (elicitation == null ? "" : "O servidor pede confirmação: " + ToolPolicy.summarize(elicitation, 400) + "\n")
                + "\n"
                + "/aprovar-acao " + a.getId() + "  ou  /recusar-acao " + a.getId() + "\n"
                + "Expira em " + TTL.toMinutes() + " min.", "/mcps"));
        return a;
    }

    private static String resumo(String toolKey, String argsJson) {
        String r = ApprovalSummary.of(toolKey, argsJson);
        return r == null ? "" : "Resumo: " + r + "\n";
    }

    public List<ToolApproval> recent(int limit) {
        return approvals.findAllByOrderByCreatedAtDesc(PageRequest.of(0, Math.min(Math.max(limit, 1), 100)));
    }

    public List<ToolApproval> pending() {
        tx.executeWithoutResult(t -> approvals.expire(OffsetDateTime.now()));
        return approvals.findByStatusOrderByCreatedAtAsc(ToolApproval.PENDING);
    }

    /** Aprova e executa. Devolve o texto para mostrar ao dono. */
    public String approve(long id) {
        ToolApproval a = claim(id, "approved");
        ToolPermission perm = catalog.permission(a.getToolKey()).orElse(null);
        String result;
        String status;
        if (perm == null || ToolPolicy.DENY.equals(perm.getPermission())) {
            // o dono bloqueou a ferramenta depois do pedido: bloqueio vence
            result = "Ferramenta bloqueada ou removida; nada foi executado.";
            status = "blocked";
        } else {
            @SuppressWarnings("unchecked")
            Map<String, Object> args = (Map<String, Object>) MiniJson.parseObject(a.getArgsJson());
            ToolGateway.Outcome out = gateway.getObject().run(perm, args, a.getConversationId(), true, id);
            result = out.text();
            status = out.status();
        }
        String finalResult = result;
        boolean excluida = Boolean.TRUE.equals(tx.execute(t -> approvals.findById(id).map(x -> {
            if (x.getConversationId() == null) return true;
            x.decide(x.getStatus(), finalResult);
            return false;
        }).orElse(false)));
        if (excluida) { // a conversa foi excluída durante a execução: nada de texto dela é regravado
            catalog.record(null, a.getToolKey(), null, null, status, null, null);
            return ("ok".equals(status) ? "✅" : "⚠️") + " Aprovação #" + id + " (" + a.getToolKey() + ") executada.";
        }
        catalog.record(a.getConversationId(), a.getToolKey(), a.getArgsJson(), result, status, null, null);

        String reply = ("ok".equals(status) ? "✅" : "⚠️") + " Aprovação #" + id + " (" + a.getToolKey() + "): "
                + ToolPolicy.summarize(result, 4000);
        // entra no histórico: o modelo (qualquer um) sabe o que aconteceu na próxima mensagem
        conversations.append(a.getConversationId(), "assistant", reply, null, null);
        return reply;
    }

    public String deny(long id) {
        ToolApproval a = claim(id, "denied");
        catalog.record(a.getConversationId(), a.getToolKey(), a.getArgsJson(), "recusada pelo dono", "denied", null, null);
        String reply = "🚫 Aprovação #" + id + " recusada. Nada foi executado.";
        conversations.append(a.getConversationId(), "assistant", reply, null, null);
        return reply;
    }

    /** Troca pending -> decisão com UPDATE condicional: duas aprovações simultâneas não executam duas vezes. */
    private ToolApproval claim(long id, String decision) {
        return tx.execute(t -> {
            int changed = approvals.claim(id, decision, OffsetDateTime.now());
            if (changed == 0) {
                approvals.expire(OffsetDateTime.now());
                ToolApproval a = approvals.findById(id)
                        .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Aprovação #" + id + " não existe."));
                throw new BusinessException(HttpStatus.CONFLICT, "Aprovação #" + id + " já está "
                        + label(a.getStatus()) + ".");
            }
            return approvals.findById(id).orElseThrow();
        });
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireNow() {
        approvals.expire(OffsetDateTime.now());
    }

    static String label(String status) {
        return switch (status) {
            case "approved" -> "aprovada";
            case "denied" -> "recusada";
            case "expired" -> "expirada";
            default -> status;
        };
    }
}
