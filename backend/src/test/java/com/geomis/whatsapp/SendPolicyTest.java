package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SendPolicyTest {

    static final String AGENTE = "120363000000000001@g.us";
    static final String TERCEIROS = "120363000000000002@g.us";

    SettingsService settings = mock(SettingsService.class);
    WriteTargetRepository targets = mock(WriteTargetRepository.class);
    GroupDirectory groups = mock(GroupDirectory.class);
    SendPolicy policy;

    @BeforeEach
    void setUp() {
        when(settings.agentGroupJid()).thenReturn(Optional.of(AGENTE));
        policy = new SendPolicy(settings, targets, groups);
    }

    /** Tamanhos como estão no banco (find) e como a Evolution responde ao vivo (refresh). */
    private void grupos(Integer tamanhoAgente, Integer tamanhoTerceiros) {
        var agente = Optional.of(new EvolutionClient.Group(AGENTE, "Agente", tamanhoAgente));
        var terceiros = Optional.of(new EvolutionClient.Group(TERCEIROS, "Time", tamanhoTerceiros));
        when(groups.find(AGENTE)).thenReturn(agente);
        when(groups.find(TERCEIROS)).thenReturn(terceiros);
        when(groups.refresh(AGENTE)).thenReturn(agente);
        when(groups.refresh(TERCEIROS)).thenReturn(terceiros);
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
    void conversaLiberadaPodeEscrever() {
        grupos(1, 5);
        when(targets.existsByChatJid(TERCEIROS)).thenReturn(true);
        assertTrue(policy.canSend(TERCEIROS));
    }

    @Test
    void naoDeixaDefinirGrupoComOutrasPessoasComoGrupoDoAgente() {
        grupos(1, 5);
        assertThrows(BusinessException.class, () -> policy.requirePrivateGroup(TERCEIROS));
        assertDoesNotThrow(() -> policy.requirePrivateGroup(AGENTE));
        verify(groups).refresh(TERCEIROS); // definir o grupo confere ao vivo, não só o banco
    }

    @Test
    void semInformacaoDoGrupoNaoBloqueiaOGrupoDoAgente() {
        grupos(null, null);
        assertTrue(policy.canSend(AGENTE));
        when(groups.find(AGENTE)).thenReturn(Optional.empty());
        assertTrue(policy.canSend(AGENTE));
    }

    @Test
    void conferirEnvioNaoChamaAEvolution() {
        grupos(1, 5);
        policy.canSend(AGENTE);
        policy.agentGroupIsShared();
        verify(groups, never()).refresh(any());
    }
}
