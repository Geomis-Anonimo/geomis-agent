package com.geomis.command;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CommandService {

    private final Map<String, Command> commands;

    public CommandService(List<Command> commands) {
        this.commands = commands.stream().collect(Collectors.toUnmodifiableMap(Command::name, Function.identity()));
    }

    public CommandResolver.Resolution resolve(String text) {
        return CommandResolver.resolve(text, commands.keySet());
    }

    public String run(String name, Command.Context ctx) {
        return commands.get(name).run(ctx);
    }

    public static String typoMessage(CommandResolver.Typo typo) {
        if (typo.suggestion() != null) {
            return "⚠️ Não reconheci \"" + typo.typed() + "\".\nVocê quis dizer " + typo.suggestion() + "?";
        }
        return "⚠️ Não reconheci \"" + typo.typed() + "\".\nDigite /ajuda-agente para ver os comandos.";
    }
}
