package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SendPolicyTest {

    static final String AGENTE = "120363000000000001@g.us";
    static final String TERCEIROS = "120363000000000002@g.us";

    SettingsService settings = mock(SettingsService.class);
    WriteTargetRepository targets = mock(WriteTargetRepository.class);
    EvolutionClient evolution = mock(EvolutionClient.class);
    SendPolicy policy;

    @BeforeEach
    void setUp() {
        when(settings.agentGroupJid()).thenReturn(Optional.of(AGENTE));
        policy = new SendPolicy(settings, targets, evolution);
    }

    private void grupos(Integer tamanhoAgente, Integer tamanhoTerceiros) {
        when(evolution.fetchGroups()).thenReturn(List.of(
                new EvolutionClient.Group(AGENTE, "Agente", tamanhoAgente),
                new EvolutionClient.Group(TERCEIROS, "Time", tamanhoTerceiros)));
    }

    @Test
    void grupoDoAgenteSoComODonoPodeEscrever() {
        grupos(1, 5);
        assertTrue(policy.canSend(AGENTE));
        assertFalse(policy.agentGroupIsShared());
    }

    @Test
    void grupoDoAgenteComOutrasPessoasEhBloqueado() {
        grupos(3, 5);
        assertFalse(policy.canSend(AGENTE));
        assertTrue(policy.agentGroupIsShared());
    }

    @Test
    void conversaNaoLiberadaEhBloqueada() {
        grupos(1, 5);
        assertFalse(policy.canSend(TERCEIROS));
        assertFalse(policy.canSend(null));
    }

    @Test
    void conversaLiberadaNasConfiguracoesPodeEscrever() {
        grupos(1, 5);
        when(targets.existsByChatJid(TERCEIROS)).thenReturn(true);
        assertTrue(policy.canSend(TERCEIROS));
    }

    @Test
    void naoDeixaDefinirGrupoComOutrasPessoasComoGrupoDoAgente() {
        grupos(1, 5);
        assertThrows(BusinessException.class, () -> policy.requirePrivateGroup(TERCEIROS));
        assertDoesNotThrow(() -> policy.requirePrivateGroup(AGENTE));
    }

    @Test
    void semInformacaoDaEvolutionNaoBloqueiaOGrupoDoAgente() {
        grupos(null, null);
        assertTrue(policy.canSend(AGENTE));
        when(evolution.fetchGroups()).thenThrow(new RuntimeException("fora do ar"));
        policy.forget();
        assertTrue(policy.canSend(AGENTE));
    }
}
