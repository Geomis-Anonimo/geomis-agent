package com.geomis.tools;

import com.geomis.common.BusinessException;
import com.geomis.segredos.CofreDeSegredos;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Único caminho pelo qual o modelo executa algo: confere a execução (runId), a lista oferecida,
 * a permissão do dono, registra e, se for "Perguntar antes", cria a aprovação.
 * Tudo roda como quem mandou a mensagem (run.actor): numa conversa compartilhada, a ferramenta age no
 * espaço de quem pediu, com as permissões dele (REGRAS.md 19).
 */
@Service
public class ToolGateway {
    private static final Logger log = LoggerFactory.getLogger(ToolGateway.class);

    public record Outcome(String text, String status, boolean isError) {}

    private final RunRegistry runs;
    private final ToolCatalog catalog;
    private final McpServerService mcp;
    private final ApprovalService approvals;
    private final CofreDeSegredos cofre;

    public ToolGateway(RunRegistry runs, ToolCatalog catalog, McpServerService mcp, ApprovalService approvals,
                       CofreDeSegredos cofre) {
        this.cofre = cofre;
        this.runs = runs;
        this.catalog = catalog;
        this.mcp = mcp;
        this.approvals = approvals;
    }

    public Outcome execute(String runId, String toolKey, Map<String, Object> args) {
        RunRegistry.Run run = runs.find(runId).orElse(null);
        if (run == null) return new Outcome("Execução expirada ou inválida.", "error", true);
        return Atual.como(run.actor(), () -> executeAs(run, toolKey, args));
    }

    private Outcome executeAs(RunRegistry.Run run, String toolKey, Map<String, Object> args) {
        if (!run.toolKeys().contains(toolKey)) {
            return new Outcome("Ferramenta não disponível nesta conversa.", "blocked", true);
        }
        if (!RunRegistry.tryCall(run)) {
            return new Outcome("Limite de " + RunRegistry.MAX_CALLS_PER_RUN
                    + " chamadas de ferramenta por mensagem atingido. Resuma o que já foi feito.", "blocked", true);
        }
        String argsJson = MiniJson.stringify(args == null ? Map.of() : args);

        // a permissão é relida a cada chamada: mudar no painel vale na hora
        ToolPermission perm = catalog.permission(toolKey).orElse(null);
        if (perm == null || ToolPolicy.DENY.equals(perm.getPermission())) {
            catalog.record(run.conversationId(), toolKey, argsJson, null, "blocked", run.provider(), run.model());
            return new Outcome("Ferramenta bloqueada pelo dono.", "blocked", true);
        }
        boolean semAprovacao = false;
        if (ToolPolicy.ASK.equals(perm.getPermission()) && !perm.isInternal() && perm.getServer() != null) {
            // Azure DevOps: confere os dados antes de incomodar o dono (erro claro, sem criar aprovação)
            try {
                semAprovacao = mcp.preflight(perm.getServer().getId(), perm.getRemoteName(), args == null ? Map.of() : args);
            } catch (BusinessException e) {
                return preflightFailed(run, toolKey, argsJson, "Erro: " + e.getMessage());
            } catch (Exception e) {
                log.warn("Conferência prévia de {} falhou: {}", toolKey, McpServerService.safeMessage(e));
                return preflightFailed(run, toolKey, argsJson, "Erro ao conferir os dados: " + McpServerService.safeMessage(e));
            }
        }
        if (ToolPolicy.ASK.equals(perm.getPermission()) && !semAprovacao) {
            ToolApproval a = approvals.request(run.conversationId(), perm, argsJson, run.provider(), run.model());
            return new Outcome("Pedido de aprovação #" + a.getId() + " enviado ao dono. A ação NÃO foi executada ainda. "
                    + "Avise que está aguardando a aprovação (/aprovar-acao " + a.getId()
                    + ") e não tente outra forma de fazer a mesma coisa.", "pending", false);
        }

        Outcome out = run(perm, args, run.conversationId(), false, null);
        if ("elicitation".equals(out.status())) {
            // o servidor pediu confirmação numa ação sem aprovação: vira pedido de aprovação do dono
            ToolApproval a = approvals.request(run.conversationId(), perm, argsJson, run.provider(), run.model(), out.text());
            return new Outcome("O servidor pediu confirmação (" + ToolPolicy.summarize(out.text(), 200) + "). Pedido de aprovação #"
                    + a.getId() + " enviado ao dono. A ação NÃO foi executada. Avise que está aguardando a aprovação (/aprovar-acao "
                    + a.getId() + ").", "pending", false);
        }
        catalog.record(run.conversationId(), toolKey, argsJson, out.text(), out.status(), run.provider(), run.model());
        // O resultado volta para o provedor: passa pelo gateway de segredos (REGRAS.md 21)
        String paraOModelo = cofre.abrir(run.conversationId()).ocultar(out.text());
        return new Outcome(ToolResults.data(toolKey, paraOModelo), out.status(), out.isError());
    }

    private Outcome preflightFailed(RunRegistry.Run run, String toolKey, String argsJson, String text) {
        catalog.record(run.conversationId(), toolKey, argsJson, text, "error", run.provider(), run.model());
        String paraOModelo = cofre.abrir(run.conversationId()).ocultar(text);
        return new Outcome(ToolResults.data(toolKey, paraOModelo), "error", true);
    }

    /** Executa de fato (usado também quando o dono aprova). Devolve o texto cru. */
    Outcome run(ToolPermission perm, Map<String, Object> args, String conversationId, boolean approved, Long approvalId) {
        // <secret_N> vira o valor só nas skills que guardam no espaço do usuário; MCP e envios para fora recebem
        // o marcador literal (REGRAS.md 21)
        Map<String, Object> a = args == null ? Map.of() : cofre.argumentos(conversationId, perm.getToolKey(), args);
        try {
            if (perm.isInternal()) {
                InternalSkill skill = catalog.skill(perm.getToolKey())
                        .orElseThrow(() -> new BusinessException("Skill não existe mais."));
                return new Outcome(skill.run(a, new InternalSkill.Context(conversationId,
                        ToolCatalog.channelOf(conversationId))), "ok", false);
            }
            McpClient.CallResult r = mcp.call(perm.getServer().getId(), perm.getRemoteName(), a, approved, approvalId);
            if (r.pendingApproval() != null && !approved) return new Outcome(r.pendingApproval(), "elicitation", true);
            String text = r.log().isEmpty() ? r.text() : r.text() + "\n[" + String.join("; ", r.log()) + "]";
            return new Outcome(text, r.isError() ? "error" : "ok", r.isError());
        } catch (BusinessException e) {
            return new Outcome("Erro: " + e.getMessage(), "error", true);
        } catch (Exception e) {
            log.warn("Ferramenta {} falhou: {}", perm.getToolKey(), McpServerService.safeMessage(e));
            return new Outcome("Erro ao executar: " + McpServerService.safeMessage(e), "error", true);
        }
    }
}
