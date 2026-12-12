package com.geomis.tools;

import com.geomis.monitor.MonitorAlert;
import com.geomis.monitor.MonitorRule;
import com.geomis.monitor.MonitorRuleService;
import com.geomis.whatsapp.EvolutionClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Módulos do Geomis disponíveis hoje como skills do agente.
 * Lembretes, Tarefas, Documentos e Sites entram aqui quando forem migrados para o backend.
 *
 * Não existe "criar_monitoramento" de propósito: monitoramento novo só pelo modelo preenchido,
 * validado pelo Java (REGRAS.md, seção 6). O agente devolve o modelo pronto para o dono reenviar.
 */
@Configuration
public class InternalSkills {
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");

    @Bean
    InternalSkill listarMonitoramentosSkill(MonitorRuleService service) {
        return new InternalSkill() {
            public String name() { return "listar_monitoramentos"; }
            public String description() { return "Lista os monitoramentos de WhatsApp ativos (grupos/contatos e palavras-chave)."; }
            public Map<String, Object> inputSchema() { return InternalSkill.noArgs(); }
            public String run(Map<String, Object> args, Context ctx) {
                List<MonitorRule> rules = service.listActive();
                if (rules.isEmpty()) return "Nenhum monitoramento ativo.";
                StringBuilder sb = new StringBuilder();
                for (MonitorRule r : rules) {
                    sb.append('#').append(r.getId()).append(' ').append(r.isGroup() ? "grupo " : "contato ")
                      .append(r.getChatName()).append(" | palavras: ")
                      .append(r.getKeywords().isEmpty() ? "(nenhuma)" : String.join(", ", r.getKeywords()))
                      .append(" | menções: ").append(r.isNotifyMention() ? "sim" : "não").append('\n');
                }
                return sb.toString().trim();
            }
        };
    }

    @Bean
    InternalSkill removerMonitoramentoSkill(MonitorRuleService service) {
        return new InternalSkill() {
            public String name() { return "remover_monitoramento"; }
            public String description() { return "Remove (desativa) um monitoramento pelo número."; }
            public Map<String, Object> inputSchema() {
                return Map.of("type", "object",
                        "properties", Map.of("numero", Map.of("type", "integer", "minimum", 1)),
                        "required", List.of("numero"), "additionalProperties", false);
            }
            public String defaultPermission() { return ToolPolicy.ASK; }
            public boolean destructive() { return true; }
            public String run(Map<String, Object> args, Context ctx) {
                if (!(args.get("numero") instanceof Number n)) return "Erro: informe o número do monitoramento.";
                MonitorRule r = service.remove(n.longValue());
                return "Monitoramento #" + r.getId() + " (" + r.getChatName() + ") removido.";
            }
        };
    }

    @Bean
    InternalSkill listarAlertasSkill(MonitorRuleService service) {
        return new InternalSkill() {
            public String name() { return "listar_alertas"; }
            public String description() { return "Lista os avisos recentes gerados pelos monitoramentos (quem chamou, onde e trecho)."; }
            public Map<String, Object> inputSchema() {
                return Map.of("type", "object",
                        "properties", Map.of("limite", Map.of("type", "integer", "minimum", 1, "maximum", 50)),
                        "additionalProperties", false);
            }
            public String run(Map<String, Object> args, Context ctx) {
                int limit = args.get("limite") instanceof Number n ? Math.min(Math.max(n.intValue(), 1), 50) : 10;
                List<MonitorAlert> alerts = service.recentAlerts(limit);
                if (alerts.isEmpty()) return "Nenhum aviso recente.";
                StringBuilder sb = new StringBuilder();
                for (MonitorAlert a : alerts) {
                    sb.append(a.getCreatedAt().atZoneSameInstant(SP).format(DT)).append(" | ")
                      .append(a.getRule().getChatName()).append(" | ").append(a.getReason())
                      .append(" | ").append(a.getSender() == null ? "?" : a.getSender())
                      .append(": ").append(a.getExcerpt() == null ? "" : a.getExcerpt()).append('\n');
                }
                return sb.toString().trim();
            }
        };
    }

    @Bean
    InternalSkill listarGruposWhatsappSkill(com.geomis.whatsapp.GroupDirectory groups) {
        return new InternalSkill() {
            public String name() { return "listar_grupos_whatsapp"; }
            public String description() { return "Lista os nomes dos grupos do WhatsApp conectado (útil para achar o nome exato antes de monitorar)."; }
            public Map<String, Object> inputSchema() {
                return Map.of("type", "object",
                        "properties", Map.of("filtro", Map.of("type", "string", "maxLength", 60)),
                        "additionalProperties", false);
            }
            public String run(Map<String, Object> args, Context ctx) {
                String f = args.get("filtro") instanceof String s ? com.geomis.common.Text.fold(s) : "";
                List<String> names = groups.list().stream()
                        .map(EvolutionClient.Group::name)
                        .filter(n -> f.isEmpty() || com.geomis.common.Text.fold(n).contains(f))
                        .sorted().limit(100).toList();
                return names.isEmpty() ? "Nenhum grupo encontrado." : String.join("\n", names);
            }
        };
    }
}
