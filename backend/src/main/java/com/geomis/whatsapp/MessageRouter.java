package com.geomis.whatsapp;

import com.geomis.agent.AgentClient;
import com.geomis.command.Command;
import com.geomis.command.CommandResolver;
import com.geomis.command.CommandService;
import com.geomis.command.GeneralCommands;
import com.geomis.command.TemplateHandler;
import com.geomis.monitor.MonitorWatcher;
import com.geomis.settings.SettingsService;
import com.geomis.tools.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;

/** Decide o destino de cada mensagem recebida. Ver REGRAS.md, seção 4.4. */
@Component
public class MessageRouter {
    private static final Logger log = LoggerFactory.getLogger(MessageRouter.class);

    private final AgentMessenger messenger;
    private final SettingsService settings;
    private final CommandService commands;
    private final List<TemplateHandler> templates;
    private final MonitorWatcher watcher;
    private final AgentClient agent;
    private final Executor webhookExecutor;
    private final Executor agentExecutor;
    private final SendPolicy policy;
    private final ChatConversas chats;

    public MessageRouter(AgentMessenger messenger, SettingsService settings, CommandService commands,
                         List<TemplateHandler> templates, MonitorWatcher watcher, AgentClient agent,
                         @Qualifier("webhookExecutor") Executor webhookExecutor,
                         @Qualifier("agentExecutor") Executor agentExecutor, SendPolicy policy,
                         ChatConversas chats) {
        this.chats = chats;
        this.policy = policy;
        this.messenger = messenger;
        this.settings = settings;
        this.commands = commands;
        this.templates = templates;
        this.watcher = watcher;
        this.agent = agent;
        this.webhookExecutor = webhookExecutor;
        this.agentExecutor = agentExecutor;
    }

    /** Chamado pelo webhook. Retorna na hora; o processamento é assíncrono. */
    public void dispatch(IncomingMessage msg) {
        if (!msg.fromMe()) com.geomis.metricas.RecebidasWhatsApp.contar(); // só a contagem, para o alarme de parada
        webhookExecutor.execute(() -> safely(() -> route(msg)));
    }

    void route(IncomingMessage msg) {
        if (messenger.wasSentByAgent(msg.id())) return;

        String text = msg.text().strip();

        // /definir-grupo-agente funciona em qualquer grupo, desde que enviado por mim
        if (msg.fromMe() && msg.isGroup() && firstWord(text).equals(GeneralCommands.DEFINIR_GRUPO)) {
            String reply = commands.run(GeneralCommands.DEFINIR_GRUPO, new Command.Context(msg.chatJid(), ""));
            // Recusado (grupo com outras pessoas): a resposta não vai para esse grupo, vai para o grupo do agente
            if (!messenger.send(msg.chatJid(), reply)) messenger.toAgentGroup(reply);
            return;
        }

        Optional<String> agentGroup = settings.agentGroupJid();
        if (agentGroup.isPresent() && agentGroup.get().equals(msg.chatJid())) {
            if (!msg.fromMe() || AgentMessenger.hasAgentPrefix(text)) return;
            // Grupo do agente com outras pessoas: não lê nem responde (o painel mostra o aviso)
            if (policy.agentGroupIsShared()) return;
            // fila de uma thread: mantém a ordem da conversa com o agente
            agentExecutor.execute(() -> safely(() -> handleOwner(msg.chatJid(), text)));
            return;
        }

        watcher.check(msg);
    }

    void handleOwner(String chatJid, String text) {
        CommandResolver.Resolution res = commands.resolve(text);

        switch (res) {
            case CommandResolver.Match m ->
                    messenger.send(chatJid, commands.run(m.name(), new Command.Context(chatJid, m.args(), chats.ativa(chatJid))));
            case CommandResolver.Typo t ->
                    messenger.send(chatJid, CommandService.typoMessage(t));
            case CommandResolver.NotCommand n -> {
                // Modelo preenchido (monitoramento, tarefa, lembrete): o Java salva, sem IA
                Optional<TemplateHandler> template = templates.stream().filter(t -> t.matches(text)).findFirst();
                if (template.isPresent()) {
                    messenger.send(chatJid, template.get().handle(text));
                } else {
                    askAgent(chatJid, text);
                }
            }
        }
    }

    private void askAgent(String chatJid, String text) {
        try {
            messenger.send(chatJid, agent.chat(chats.ativa(chatJid), text, null, ToolCatalog.CHANNEL_WHATSAPP));
        } catch (Exception e) {
            log.error("Falha ao falar com o agente", e);
            messenger.send(chatJid, "⚠️ Não consegui falar com o agente agora. Tente de novo em instantes.");
        }
    }

    private static String firstWord(String text) {
        return text.split("\\s+", 2)[0].toLowerCase();
    }

    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (Exception e) {
            log.error("Erro ao processar mensagem", e);
        }
    }
}
