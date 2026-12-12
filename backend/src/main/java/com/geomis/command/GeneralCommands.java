package com.geomis.command;

import com.geomis.agent.AgentConversation;
import com.geomis.agent.ConversationService;
import com.geomis.agent.ModelCatalog;
import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import com.geomis.whatsapp.EvolutionClient;
import com.geomis.whatsapp.SendPolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GeneralCommands {

    public static final String DEFINIR_GRUPO = "/definir-grupo-agente";

    @Bean
    Command definirGrupoAgente(SettingsService settings, EvolutionClient evolution, SendPolicy policy) {
        return new Command() {
            public String name() { return DEFINIR_GRUPO; }
            public String description() { return "Define este grupo como o grupo do agente"; }
            public String run(Context ctx) {
                if (!ctx.chatJid().endsWith("@g.us"))
                    return "⚠️ Envie este comando dentro de um grupo (crie um grupo só com você).";
                try {
                    policy.requirePrivateGroup(ctx.chatJid()); // grupo com outras pessoas nunca vira grupo do agente
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
                policy.forget();
                String name = evolution.fetchGroups().stream()
                        .filter(g -> g.jid().equals(ctx.chatJid()))
                        .map(EvolutionClient.Group::name)
                        .findFirst().orElse("Grupo do agente");
                settings.setAgentGroup(ctx.chatJid(), name);
                return "✅ Pronto! \"" + name + "\" agora é o grupo do agente.\nDigite /ajuda-agente para ver os comandos.";
            }
        };
    }

    @Bean
    Command reiniciarConversa(ConversationService conversations) {
        return new Command() {
            public String name() { return "/reiniciar-conversa"; }
            public String description() { return "Começa uma conversa nova com o agente (o histórico fica guardado, mas sai do contexto)"; }
            public String run(Context ctx) {
                conversations.resetContext(ctx.chatJid());
                return "✅ Conversa reiniciada. Pode mandar o próximo assunto.";
            }
        };
    }

    @Bean
    Command definirModelo(ConversationService conversations) {
        return new Command() {
            public String name() { return "/definir-modelo"; }
            public String usage() { return "/definir-modelo <modelo>"; }
            public String description() { return "Troca o modelo desta conversa (o histórico continua)"; }
            public String run(Context ctx) {
                String arg = ctx.args().trim();
                if (arg.isEmpty()) {
                    return "⚠️ Uso: /definir-modelo <modelo>\n\nModelos:" + ModelCatalog.helpText();
                }
                try {
                    AgentConversation c = conversations.setModel(ctx.chatJid(), arg);
                    return "✅ Modelo desta conversa: " + c.getModelAlias()
                            + (c.getModel() != null ? " (" + c.getModel() + ")" : "")
                            + "\nO histórico continua valendo.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage() + "\n\nModelos:" + ModelCatalog.helpText();
                }
            }
        };
    }

    @Bean
    Command verModelo(ConversationService conversations) {
        return new Command() {
            public String name() { return "/ver-modelo"; }
            public String description() { return "Mostra o modelo em uso nesta conversa"; }
            public String run(Context ctx) {
                AgentConversation c = conversations.getOrCreate(ctx.chatJid());
                String fb = conversations.fallback().map(f -> f.alias()).orElse("desligada");
                return "🤖 Modelo atual: " + c.getModelAlias()
                        + (c.getModel() != null ? " (" + c.getModel() + ")" : "")
                        + "\nTroca automática no limite: " + fb
                        + "\n\nPara trocar: /definir-modelo <modelo>";
            }
        };
    }

    @Bean
    Command ajudaAgente(ObjectProvider<Command> all) {
        return new Command() {
            public String name() { return "/ajuda-agente"; }
            public String description() { return "Lista os comandos"; }
            public String run(Context ctx) {
                StringBuilder sb = new StringBuilder("📖 Comandos do Geomis\n");
                all.stream()
                   .sorted((a, b) -> a.name().compareTo(b.name()))
                   .forEach(c -> sb.append("\n").append(c.usage()).append("\n   ").append(c.description()));
                sb.append("\n\nQualquer outra mensagem vai para o agente.");
                return sb.toString();
            }
        };
    }
}
