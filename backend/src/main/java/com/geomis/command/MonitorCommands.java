package com.geomis.command;

import com.geomis.common.BusinessException;
import com.geomis.monitor.MonitorRule;
import com.geomis.monitor.MonitorRuleService;
import com.geomis.monitor.MonitorTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class MonitorCommands {

    @Bean
    Command criarMonitoramento() {
        return new Command() {
            public String name() { return "/criar-monitoramento"; }
            public String description() { return "Envia o modelo para cadastrar um monitoramento"; }
            public String run(Context ctx) {
                return "Para eu começar a monitorar, copie, preencha e me envie:\n\n" + MonitorTemplate.BLANK
                        + "\n\n_Contato: use o número com DDI e DDD, ex.: 5511999999999_";
            }
        };
    }

    @Bean
    Command listarMonitoramentos(MonitorRuleService service) {
        return new Command() {
            public String name() { return "/listar-monitoramentos"; }
            public String description() { return "Lista os monitoramentos ativos"; }
            public String run(Context ctx) {
                return formatList(service.listActive());
            }
        };
    }

    @Bean
    Command removerMonitoramento(MonitorRuleService service) {
        return new Command() {
            public String name() { return "/remover-monitoramento"; }
            public String usage() { return "/remover-monitoramento <número>"; }
            public String description() { return "Remove um monitoramento pelo número"; }
            public String run(Context ctx) {
                String arg = ctx.args().replace("#", "").trim();
                if (!arg.matches("\\d+")) {
                    return "⚠️ Uso: /remover-monitoramento <número>\n\n" + formatList(service.listActive());
                }
                try {
                    MonitorRule r = service.remove(Long.parseLong(arg));
                    return "🗑️ Monitoramento #" + r.getId() + " (" + r.getChatName() + ") removido.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage() + "\n\n" + formatList(service.listActive());
                }
            }
        };
    }

    static String formatList(List<MonitorRule> rules) {
        if (rules.isEmpty()) return "📋 Nenhum monitoramento ativo.\nPara criar: /criar-monitoramento";
        StringBuilder sb = new StringBuilder("📋 Monitorados (" + rules.size() + ")\n");
        for (MonitorRule r : rules) {
            String kws = r.getKeywords().isEmpty() ? "(sem palavras-chave)" : String.join(", ", r.getKeywords());
            sb.append("\n#").append(r.getId()).append(' ')
              .append(r.isGroup() ? "👥 " : "💬 ").append(r.getChatName())
              .append("\n   ").append(kws)
              .append(" · menções: ").append(r.isNotifyMention() ? "sim" : "não");
        }
        sb.append("\n\nPara remover: /remover-monitoramento <número>");
        return sb.toString();
    }
}
