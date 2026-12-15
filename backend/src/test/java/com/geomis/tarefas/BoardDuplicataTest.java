package com.geomis.tarefas;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Time duplicado (ex.: "Módulos" e "Módulos-2"): a pasta que volta reaproveita o time, e criar na mão com nome repetido é recusado. */
class BoardDuplicataTest {
    @Test
    void timeQuePerdeuAPastaVoltaComOMesmoNome() {
        Squad velho = Squad.daPasta("modulos", "Módulos", 7L, "Sistema/Módulos");
        velho.ausente();
        velho.soltarPasta();
        assertTrue(velho.reaproveitavel(7L, "módulos"));
        assertFalse(velho.reaproveitavel(8L, "Módulos"), "outra empresa");
        assertFalse(velho.reaproveitavel(7L, "Outro"), "outro nome");

        velho.religar("Sistema/Módulos", null, null, 7L);
        velho.presente();
        assertFalse(velho.isArquivado());
        assertEquals("modulos", velho.getSlug());
    }

    @Test
    void timeCriadoNaMaoNaoEReaproveitado() {
        Squad manual = new Squad("modulos", "Módulos", 0);
        assertFalse(manual.reaproveitavel(null, "Módulos"));
        Squad arquivadoNaMao = new Squad("x", "Módulos", 0);
        arquivadoNaMao.editar("x", "Módulos", 0, true);
        assertFalse(arquivadoNaMao.reaproveitavel(null, "Módulos"));
    }

    @Test
    void projetoQuePerdeuAPastaVolta() {
        Projeto p = Projeto.daPasta(3L, "site", "site", null, "A/B/projects/site");
        p.ausente();
        p.soltarPasta();
        assertTrue(p.reaproveitavel(3L, "Site"));
        assertFalse(p.reaproveitavel(4L, "site"));
    }

    @Test
    void criarSquadComNomeRepetidoEhRecusado() {
        SquadRepository sr = mock(SquadRepository.class);
        Squad existente = new Squad("modulos", "Módulos", 0);
        ReflectionTestUtils.setField(existente, "id", 1L);
        when(sr.findAllByOrderByOrdemAscNomeAsc()).thenReturn(List.of(existente));
        TarefaService svc = new TarefaService(sr, mock(ProjetoRepository.class), mock(TarefaRepository.class));
        var ex = assertThrows(BusinessException.class,
                () -> svc.salvarSquad(null, new TarefaService.SquadInput("modulos-3", "módulos", null, false)));
        assertTrue(ex.getMessage().contains("Já existe um squad"));
        verify(sr, never()).save(any());
    }
}
