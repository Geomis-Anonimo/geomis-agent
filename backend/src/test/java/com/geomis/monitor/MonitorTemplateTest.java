package com.geomis.monitor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MonitorTemplateTest {

    @Test
    void parseDeGrupoValido() {
        var r = MonitorTemplate.parse("""
                --Monitoramento pelo Agente--
                É grupo?: sim
                Nome do grupo ou número do contato: Time Backend
                Palavras-chave (separe por vírgula): deploy, produção, deploy
                Avisar quando me mencionarem?: não""");
        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.input().isGroup());
        assertEquals("Time Backend", r.input().target());
        assertEquals(List.of("deploy", "produção"), r.input().keywords());
        assertFalse(r.input().notifyMention());
    }

    @Test
    void aceitaSemAcentoEMaiusculas() {
        var r = MonitorTemplate.parse("""
                --MONITORAMENTO PELO AGENTE--
                e grupo?: Nao
                nome do grupo ou numero do contato: +55 (11) 99999-9999
                palavras-chave: orçamento
                avisar quando me mencionarem?: S""");
        assertTrue(r.ok(), r.errors().toString());
        assertFalse(r.input().isGroup());
    }

    @Test
    void contatoPrecisaDeNumero() {
        var r = MonitorTemplate.parse("""
                --Monitoramento pelo Agente--
                É grupo?: não
                Nome do grupo ou número do contato: João
                Palavras-chave (separe por vírgula): orçamento""");
        assertFalse(r.ok());
    }

    @Test
    void semPalavraChaveESemMencaoEhErro() {
        var r = MonitorTemplate.parse("""
                --Monitoramento pelo Agente--
                É grupo?: sim
                Nome do grupo ou número do contato: Família
                Palavras-chave (separe por vírgula):
                Avisar quando me mencionarem?: não""");
        assertFalse(r.ok());
    }

    @Test
    void modeloEmBrancoGeraErrosClaros() {
        var r = MonitorTemplate.parse(MonitorTemplate.BLANK);
        assertFalse(r.ok());
        assertTrue(r.errors().stream().anyMatch(e -> e.contains("Nome do grupo")));
    }

    @Test
    void palavraChavePorPalavraInteira() {
        assertEquals("deploy", KeywordMatcher.firstMatch("Vamos fazer o DEPLOY hoje?", List.of("deploy")).orElse(null));
        assertEquals("produção", KeywordMatcher.firstMatch("caiu a producao!", List.of("produção")).orElse(null));
        assertTrue(KeywordMatcher.firstMatch("redeployment amanhã", List.of("deploy")).isEmpty());
    }
}
