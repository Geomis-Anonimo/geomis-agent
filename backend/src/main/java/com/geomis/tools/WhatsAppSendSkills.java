package com.geomis.tools;

import com.geomis.whatsapp.OutboundService;
import com.geomis.whatsapp.ScheduledMessage;
import com.geomis.whatsapp.WriteTarget;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Escrita do agente em conversas de terceiros (REGRAS.md, seção 4.1). Só nas conversas que o dono liberou em
 * Configurações → Agente no WhatsApp; o envio é conferido de novo pela SendPolicy no AgentMessenger.
 */
@Configuration
public class WhatsAppSendSkills {
    static final String SEND = "enviar_mensagem_whatsapp";
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    @Bean
    InternalSkill enviarMensagemWhatsappSkill(OutboundService service) {
        return new InternalSkill() {
            public String name() { return SEND; }
            public String description() {
                return "Envia (agora ou agendado) uma mensagem num grupo ou contato do WhatsApp que o dono liberou para escrita. "
                        + "Use SOMENTE quando o dono pedir explicitamente para mandar algo; nunca responda conversas de terceiros "
                        + "por conta própria. Para agendar, informe 'quando' no horário de Brasília.";
            }
            public Map<String, Object> inputSchema() {
                return Map.of("type", "object",
                        "properties", Map.of(
                                "conversa", Map.of("type", "string", "minLength", 1, "maxLength", 120,
                                        "description", "Nome do grupo ou número do contato (veja listar_conversas_liberadas)"),
                                "texto", Map.of("type", "string", "minLength", 1, "maxLength", 2000),
                                "quando", Map.of("type", "string", "maxLength", 25,
                                        "description", "Opcional. AAAA-MM-DDTHH:MM ou HH:MM (hoje), horário de Brasília. Vazio = agora.")),
                        "required", List.of("conversa", "texto"), "additionalProperties", false);
            }
            public String defaultPermission() { return ToolPolicy.ASK; }
            public boolean destructive() { return true; }
            public String run(Map<String, Object> args, Context ctx) {
                return service.sendOrSchedule(str(args, "conversa"), str(args, "texto"), str(args, "quando"), ctx.conversationId());
            }
        };
    }

    @Bean
    InternalSkill listarConversasLiberadasSkill(OutboundService service) {
        return new InternalSkill() {
            public String name() { return "listar_conversas_liberadas"; }
            public String description() { return "Lista os grupos e contatos do WhatsApp em que o dono liberou escrita do agente."; }
            public Map<String, Object> inputSchema() { return InternalSkill.noArgs(); }
            public String run(Map<String, Object> args, Context ctx) {
                List<WriteTarget> all = service.targets();
                if (all.isEmpty()) return "Nenhuma conversa liberada. O dono libera em Configurações → Agente no WhatsApp.";
                StringBuilder sb = new StringBuilder();
                for (WriteTarget t : all) sb.append(t.isGroup() ? "grupo: " : "contato: ").append(t.getChatName()).append('\n');
                return sb.toString().trim();
            }
        };
    }

    @Bean
    InternalSkill listarMensagensAgendadasSkill(OutboundService service) {
        return new InternalSkill() {
            public String name() { return "listar_mensagens_agendadas"; }
            public String description() { return "Lista as mensagens de WhatsApp agendadas que ainda não foram enviadas."; }
            public Map<String, Object> inputSchema() { return InternalSkill.noArgs(); }
            public String run(Map<String, Object> args, Context ctx) {
                List<ScheduledMessage> list = service.pending();
                if (list.isEmpty()) return "Nenhuma mensagem agendada.";
                StringBuilder sb = new StringBuilder();
                for (ScheduledMessage m : list) {
                    sb.append('#').append(m.getId()).append(' ')
                      .append(m.getSendAt().atZoneSameInstant(OutboundService.ZONE).format(DT))
                      .append(" | ").append(m.getChatName()).append(" | ").append(m.getText()).append('\n');
                }
                return sb.toString().trim();
            }
        };
    }

    @Bean
    InternalSkill cancelarMensagemAgendadaSkill(OutboundService service) {
        return new InternalSkill() {
            public String name() { return "cancelar_mensagem_agendada"; }
            public String description() { return "Cancela uma mensagem de WhatsApp agendada pelo número."; }
            public Map<String, Object> inputSchema() {
                return Map.of("type", "object",
                        "properties", Map.of("numero", Map.of("type", "integer", "minimum", 1)),
                        "required", List.of("numero"), "additionalProperties", false);
            }
            public String run(Map<String, Object> args, Context ctx) {
                if (!(args.get("numero") instanceof Number n)) return "Erro: informe o número do agendamento.";
                ScheduledMessage m = service.cancel(n.longValue());
                return "Agendamento #" + m.getId() + " (" + m.getChatName() + ") cancelado.";
            }
        };
    }

    private static String str(Map<String, Object> args, String key) {
        return args.get(key) instanceof String s ? s : null;
    }
}
