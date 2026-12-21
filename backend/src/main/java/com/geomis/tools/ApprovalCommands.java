package com.geomis.tools;

import com.geomis.command.Command;
import com.geomis.common.BusinessException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/** Aprovação de ações pelo WhatsApp. Seguem o padrão /<ação>-<recurso> (REGRAS.md, seção 5). */
@Configuration
public class ApprovalCommands {

    @Bean
    Command aprovarAcao(ApprovalService approvals, List<AcaoExterna> externas) {
        return new Command() {
            public String name() { return "/aprovar-acao"; }
            public String usage() { return "/aprovar-acao <número>"; }
            public String description() { return "Aprova e executa uma ação que o agente pediu"; }
            public String run(Context ctx) {
                String args = ctx.args() == null ? "" : ctx.args().trim();
                // "parar": confirmação reforçada de escalar para 0 (só vale para ações de módulo)
                boolean parar = args.toLowerCase().endsWith(" parar");
                Long id = parseId(parar ? args.substring(0, args.length() - " parar".length()) : args);
                if (id == null) return "⚠️ Uso: /aprovar-acao <número>. Veja os pendentes com /listar-acoes";
                try {
                    for (AcaoExterna e : externas) if (e.tem(id)) return e.aprovar(id, parar ? "parar" : "");
                    return approvals.approve(id);
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    @Bean
    Command recusarAcao(ApprovalService approvals, List<AcaoExterna> externas) {
        return new Command() {
            public String name() { return "/recusar-acao"; }
            public String usage() { return "/recusar-acao <número>"; }
            public String description() { return "Recusa uma ação que o agente pediu"; }
            public String run(Context ctx) {
                Long id = parseId(ctx.args());
                if (id == null) return "⚠️ Uso: /recusar-acao <número>";
                try {
                    for (AcaoExterna e : externas) if (e.tem(id)) return e.recusar(id);
                    return approvals.deny(id);
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    @Bean
    Command listarAcoes(ApprovalService approvals, List<AcaoExterna> externas) {
        return new Command() {
            public String name() { return "/listar-acoes"; }
            public String description() { return "Lista as ações aguardando sua aprovação"; }
            public String run(Context ctx) {
                List<ToolApproval> list = approvals.pending();
                String outras = externas.stream().map(AcaoExterna::pendentes).filter(t -> !t.isBlank())
                        .collect(java.util.stream.Collectors.joining("\n"));
                if (list.isEmpty() && outras.isBlank()) return "Nenhuma ação aguardando aprovação.";
                StringBuilder sb = new StringBuilder("🔐 Aguardando aprovação\n");
                for (ToolApproval a : list) {
                    long min = Math.max(0, Duration.between(OffsetDateTime.now(), a.getExpiresAt()).toMinutes());
                    sb.append("\n#").append(a.getId()).append(' ').append(a.getToolKey())
                      .append(" (expira em ").append(min).append(" min)\n   ")
                      .append(ApprovalSummary.of(a.getToolKey(), a.getArgsJson()) != null
                              ? ToolPolicy.summarize(ApprovalSummary.of(a.getToolKey(), a.getArgsJson()), 300)
                              : ToolPolicy.summarize(a.getArgsJson(), 200));
                }
                if (!outras.isBlank()) sb.append('\n').append(outras);
                return sb.append("\n\n/aprovar-acao <n> ou /recusar-acao <n>").toString();
            }
        };
    }

    static Long parseId(String args) {
        String s = args == null ? "" : args.trim().replaceFirst("^#", "");
        if (!s.matches("\\d{1,12}")) return null;
        return Long.parseLong(s);
    }
}
