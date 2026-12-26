package com.geomis.command;

import com.geomis.agent.AgentConversation;
import com.geomis.agent.ConversationService;
import com.geomis.agent.ModelCatalog;
import com.geomis.agent.ModeloService;
import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import com.geomis.whatsapp.ChatConversas;
import com.geomis.whatsapp.EvolutionClient;
import com.geomis.whatsapp.GroupDirectory;
import com.geomis.whatsapp.SendPolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GeneralCommands {

    public static final String DEFINIR_GRUPO = "/definir-grupo-agente";

    @Bean
    Command definirGrupoAgente(SettingsService settings, GroupDirectory groups, SendPolicy policy) {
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
                String name = groups.find(ctx.chatJid())
                        .map(EvolutionClient.Group::name)
                        .orElse("Grupo do agente");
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
                conversations.resetContext(ctx.conversationId());
                return "✅ Conversa reiniciada. Pode mandar o próximo assunto.";
            }
        };
    }

    @Bean
    Command excluirConversa(ConversationService conversations) {
        return new Command() {
            public String name() { return "/excluir-conversa"; }
            public String usage() { return "/excluir-conversa confirmar"; }
            public String description() {
                return "Apaga de vez o histórico desta conversa guardado no Geomis (não apaga nada do WhatsApp do celular). "
                        + "Sem \"confirmar\", só avisa quantas mensagens seriam apagadas";
            }
            public String run(Context ctx) {
                String arg = ctx.args().trim();
                if (arg.equalsIgnoreCase("confirmar")) {
                    conversations.deleteChat(ctx.conversationId());
                    return "✅ Conversa apagada. A próxima mensagem começa uma conversa nova.";
                }
                if (!arg.isEmpty()) return "⚠️ Uso: /excluir-conversa confirmar";
                long n = conversations.messageCount(ctx.conversationId());
                return "⚠️ Isto apaga de vez, do banco do Geomis, o histórico desta conversa (" + n
                        + (n == 1 ? " mensagem" : " mensagens") + ") e a sessão do agente. Não tem volta."
                        + "\nO WhatsApp do celular não muda: as mensagens continuam lá."
                        + "\n\nPara confirmar, envie: /excluir-conversa confirmar";
            }
        };
    }

    @Bean
    Command arquivarConversa(ConversationService conversations) {
        return new Command() {
            public String name() { return "/arquivar-conversa"; }
            public String description() {
                return "Arquiva a conversa atual: sai dos Recentes, mas continua guardada (recupere no painel, em Arquivadas)";
            }
            public String run(Context ctx) {
                if (!conversations.archiveChat(ctx.conversationId())) return "⚠️ Não há conversa para arquivar.";
                return "✅ Conversa arquivada. Para recuperar, abra o painel em Recentes → Arquivadas."
                        + "\nSe você mandar outra mensagem nesta mesma conversa do chat, ela volta para os Recentes "
                        + "(para começar outro assunto: /reiniciar-conversa).";
            }
        };
    }

    @Bean
    Command listarConversas(ChatConversas chats) {
        return new Command() {
            public String name() { return "/listar-conversas"; }
            public String description() { return "Lista as 10 conversas mais recentes (app e WhatsApp), numeradas"; }
            public String run(Context ctx) { return chats.listar(ctx.chatJid()); }
        };
    }

    @Bean
    Command continuarConversa(ChatConversas chats) {
        return new Command() {
            public String name() { return "/continuar-conversa"; }
            public String usage() { return "/continuar-conversa <número>"; }
            public String description() {
                return "Este chat passa a falar na conversa de número <número> da última /listar-conversas. "
                        + "Sem número (ou \"atual\"), volta para a conversa própria do chat";
            }
            public String run(Context ctx) { return chats.continuar(ctx.chatJid(), ctx.args()); }
        };
    }

    @Bean
    Command definirModelo(ModeloService modelos) {
        return new Command() {
            public String name() { return "/definir-modelo"; }
            public String usage() { return "/definir-modelo <modelo>"; }
            public String description() { return "Troca o modelo desta conversa (o histórico continua; o esforço se ajusta ao modelo)"; }
            public String run(Context ctx) {
                String arg = ctx.args().trim();
                if (arg.isEmpty()) {
                    return "⚠️ Uso: /definir-modelo <modelo>\n\nModelos:" + modelos.ajudaModelos();
                }
                try {
                    ModeloService.Result r = modelos.trocarModelo(ctx.conversationId(), arg);
                    AgentConversation c = r.conversation();
                    return "✅ Modelo desta conversa: " + c.getModelAlias()
                            + (c.getModel() != null ? " (" + c.getModel() + ")" : "")
                            + esforcoLinha(c)
                            + (r.note() != null ? "\n⚠️ " + r.note() : "")
                            + "\nO histórico continua valendo.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage() + "\n\nModelos:" + modelos.ajudaModelos();
                }
            }
        };
    }

    @Bean
    Command definirEsforco(ModeloService modelos, ConversationService conversations) {
        return new Command() {
            public String name() { return "/definir-esforco"; }
            public String usage() { return "/definir-esforco <baixo|medio|alto|extra|max>"; }
            public String description() { return "Troca o esforço (raciocínio) do modelo desta conversa; extra e max gastam mais tokens e demoram mais"; }
            public String run(Context ctx) {
                AgentConversation atual = conversations.getOrCreate(ctx.conversationId());
                String arg = ctx.args().trim();
                if (arg.isEmpty()) {
                    return "⚠️ Uso: /definir-esforco <baixo|medio|alto|extra|max>\n" + aceitos(atual);
                }
                try {
                    AgentConversation c = modelos.trocarEsforco(ctx.conversationId(), arg).conversation();
                    String aviso = ("extra".equals(c.getEffort()) || "max".equals(c.getEffort()))
                            ? "\nAtenção: esse nível gasta mais tokens e demora mais." : "";
                    return "✅ Esforço desta conversa: " + (c.getEffort() == null ? "padrão do modelo" : ModelCatalog.effortLabel(c.getEffort()))
                            + aviso;
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage() + "\n" + aceitos(atual);
                }
            }
            private String aceitos(AgentConversation c) {
                return c.supportedEfforts().isEmpty()
                        ? "O modelo atual (" + c.getModelAlias() + ") não tem ajuste de esforço."
                        : "Aceitos no modelo atual (" + c.getModelAlias() + "): " + ModeloService.rotulos(c.supportedEfforts()) + ".";
            }
        };
    }

    @Bean
    Command verModelo(ConversationService conversations) {
        return new Command() {
            public String name() { return "/ver-modelo"; }
            public String description() { return "Mostra o modelo e o esforço em uso nesta conversa"; }
            public String run(Context ctx) {
                AgentConversation c = conversations.getOrCreate(ctx.conversationId());
                String fb = conversations.fallback().map(f -> f.alias()).orElse("desligada");
                return "🤖 Modelo atual: " + c.getModelAlias()
                        + (c.getModel() != null ? " (" + c.getModel() + ")" : "")
                        + (c.supportedEfforts().isEmpty() ? "\nEsforço: este modelo não tem ajuste de esforço" : esforcoLinha(c))
                        + "\nTroca automática no limite: " + fb
                        + "\n\nPara trocar: /definir-modelo <modelo> · /definir-esforco <baixo|medio|alto|extra|max>";
            }
        };
    }

    private static String esforcoLinha(AgentConversation c) {
        if (c.supportedEfforts().isEmpty()) return "";
        return "\nEsforço: " + (c.getEffort() == null ? "padrão do modelo" : ModelCatalog.effortLabel(c.getEffort()));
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
