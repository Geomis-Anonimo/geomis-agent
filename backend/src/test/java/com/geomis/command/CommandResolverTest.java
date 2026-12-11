package com.geomis.command;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CommandResolverTest {

    static final Set<String> NAMES = Set.of(
            "/criar-monitoramento", "/listar-monitoramentos", "/remover-monitoramento",
            "/definir-grupo-agente", "/reiniciar-conversa", "/ajuda-agente");

    @Test
    void reconheceComandoComArgumento() {
        var r = CommandResolver.resolve("/remover-monitoramento 2", NAMES);
        var m = assertInstanceOf(CommandResolver.Match.class, r);
        assertEquals("/remover-monitoramento", m.name());
        assertEquals("2", m.args());
    }

    @Test
    void ignoraMaiusculas() {
        assertInstanceOf(CommandResolver.Match.class, CommandResolver.resolve("/LISTAR-MONITORAMENTOS", NAMES));
    }

    @Test
    void caminhosEUrlsNaoSaoComando() {
        assertInstanceOf(CommandResolver.NotCommand.class, CommandResolver.resolve("/home/messias/projetos", NAMES));
        assertInstanceOf(CommandResolver.NotCommand.class, CommandResolver.resolve("/api/v1/users salva esse", NAMES));
        assertInstanceOf(CommandResolver.NotCommand.class, CommandResolver.resolve("https://site.com/docs", NAMES));
        assertInstanceOf(CommandResolver.NotCommand.class, CommandResolver.resolve("/tmp", NAMES));
    }

    @Test
    void sugereComandoParecido() {
        var r = CommandResolver.resolve("/remover-monitoramentos", NAMES);
        var t = assertInstanceOf(CommandResolver.Typo.class, r);
        assertEquals("/remover-monitoramento", t.suggestion());
    }

    @Test
    void formatoDeComandoSemSugestaoProxima() {
        var t = assertInstanceOf(CommandResolver.Typo.class, CommandResolver.resolve("/fazer-cafe-agora", NAMES));
        assertNull(t.suggestion());
    }
}
