package com.geomis.docagente;

import com.geomis.agent.AgentClient;
import com.geomis.common.BusinessException;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocNode;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import com.geomis.evolucao.PedidoMensagemRepository;
import com.geomis.notify.NotificationService;
import com.geomis.docs.AreaAgente;
import com.geomis.docs.AreaAgenteService;
import com.geomis.tarefas.Projeto;
import com.geomis.tarefas.Squad;
import com.geomis.tarefas.Tarefa;
import com.geomis.tarefas.TarefaService;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Conclusão de uma evolução (REGRAS.md 15.3): README atualizado, ou tarefa no squad/projeto certo. */
class DocAgenteAtualizacaoTest {
    static final String PASTA = AreaAgente.AREA;
    static final String README = PASTA + "/projects/chat-agente/README.md";
    static final String ANA = "ana@x.com";

    final Map<String, List<String>> pastasPorDono = new HashMap<>();
    final Map<String, String> readmes = new HashMap<>();
    List<String> pastasDocs;
    List<Squad> squads = new ArrayList<>();
    List<Projeto> projetos = new ArrayList<>();
    DocService docs;
    AgentClient agent;
    TarefaService tarefas;
    DocAgenteAtualizacao atualizacao;

    @BeforeEach
    void preparar() {
        pastasDocs = new ArrayList<>(List.of(AreaAgente.RAIZ, PASTA, PASTA + "/projects", PASTA + "/projects/chat-agente",
                PASTA + "/projects/evolucao-codigo"));
        pastasPorDono.put(ANA, pastasDocs);
        readmes.put(README, "# Chat\n## Estado atual\nantigo\n");

        AreaAgenteService area = mock(AreaAgenteService.class);
        DocNodeRepository nodes = mock(DocNodeRepository.class);
        when(nodes.findByPath(anyString())).thenAnswer(i -> pastasPorDono.getOrDefault(Atual.tenant(), List.of()).contains(i.<String>getArgument(0))
                ? Optional.of(new DocNode(i.getArgument(0), true)) : Optional.empty());
        docs = mock(DocService.class);
        when(docs.tree()).thenAnswer(i -> pastasPorDono.getOrDefault(Atual.tenant(), List.of()).stream().map(p -> new DocEntry(p, true, 0, null)).toList());
        when(docs.read(anyString())).thenAnswer(i -> {
            String c = readmes.get(i.<String>getArgument(0));
            if (c == null) throw new BusinessException("não existe");
            DocNode n = new DocNode(i.getArgument(0), false);
            n.setContent(c);
            return n;
        });
        agent = mock(AgentClient.class);
        tarefas = mock(TarefaService.class);
        when(tarefas.listarSquads(false)).thenAnswer(i -> squads);
        when(tarefas.listarProjetos(null, false)).thenAnswer(i -> projetos);
        Tarefa t = mock(Tarefa.class);
        when(t.getId()).thenReturn(7L);
        when(tarefas.criar(any())).thenReturn(t);
        atualizacao = new DocAgenteAtualizacao(new DocAgenteService(nodes, docs, area), docs, agent, tarefas,
                mock(NotificationService.class), mock(PedidoMensagemRepository.class));

        Squad sq = mock(Squad.class);
        when(sq.getId()).thenReturn(10L);
        when(sq.getNome()).thenReturn("agente");
        when(sq.getPasta()).thenReturn(PASTA);
        squads.add(sq);
        Projeto pr = mock(Projeto.class);
        when(pr.getId()).thenReturn(20L);
        when(pr.getSquadId()).thenReturn(10L);
        when(pr.getNome()).thenReturn("chat-agente");
        when(pr.getPasta()).thenReturn(PASTA + "/projects/chat-agente");
        projetos.add(pr);
    }

    DocAgenteAtualizacao.Evolucao evolucao(String modulo) {
        return new DocAgenteAtualizacao.Evolucao(ANA, UUID.randomUUID(), "Botão Parar", "agente/botao-parar-abc123", modulo,
                "Agora o botão Parar interrompe a execução.");
    }

    DocAgenteAtualizacao.Resultado rodar(DocAgenteAtualizacao.Evolucao ev) {
        return Atual.como(ev.owner(), () -> atualizacao.processar(ev));
    }

    @Test
    void comModuloOReadmeEAtualizadoPeloGeomis() {
        when(agent.chat(anyString(), anyString(), any(), eq("web"))).thenAnswer(i -> {
            readmes.put(README, readmes.get(README) + "## Histórico\n- hoje: Botão Parar\n");
            return "Atualizei o README.";
        });
        var r = rodar(evolucao("chat-agente"));
        assertEquals(DocAgenteAtualizacao.Tipo.README_ATUALIZADO, r.tipo());
        verify(tarefas, never()).criar(any());
        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(agent).chat(startsWith("web:evolucao-"), texto.capture(), isNull(), eq("web"));
        assertTrue(texto.getValue().contains(README));
        assertTrue(texto.getValue().contains("Botão Parar") && texto.getValue().contains("agente/botao-parar-abc123"));
        assertTrue(texto.getValue().contains("Agora o botão Parar interrompe a execução."), "resumo final vai junto");
        assertTrue(texto.getValue().contains("Estado atual") && texto.getValue().contains("Histórico"));
    }

    @Test
    void notaDoPrEhGravadaNoReadmeSemChatNemTarefa() {
        var ev = new DocAgenteAtualizacao.Evolucao(ANA, UUID.randomUUID(), "Botão Parar", "agente/botao-parar-abc123", null, "r",
                Map.of("chat-agente", "## Estado atual\nParar interrompe a execução.\n\n## Histórico\nBotão Parar novo.\n"));
        var r = rodar(ev);
        assertEquals(DocAgenteAtualizacao.Tipo.README_ATUALIZADO, r.tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
        verify(tarefas, never()).criar(any());
        var gravado = ArgumentCaptor.forClass(String.class);
        verify(docs).writeAgente(eq(README), gravado.capture());
        assertTrue(gravado.getValue().contains("Parar interrompe a execução."));
        assertFalse(gravado.getValue().contains("antigo"));
        assertTrue(gravado.getValue().contains("Botão Parar: Botão Parar novo."));
    }

    @Test
    void semModuloCriaTarefaNoSquadDaPasta() {
        var r = rodar(evolucao(null));
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, r.tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
        var in = ArgumentCaptor.forClass(TarefaService.TarefaInput.class);
        verify(tarefas).criar(in.capture());
        assertEquals(10L, in.getValue().squadId());
        assertNull(in.getValue().projetoId());
        assertEquals("Atualizar README do módulo após evolução: Botão Parar", in.getValue().titulo());
        assertEquals(PASTA + "/README.md", in.getValue().link());
        assertTrue(in.getValue().descricao().contains("Agora o botão Parar interrompe a execução."));
    }

    @Test
    void moduloQueNaoExisteMaisTrataComoSemModulo() {
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, rodar(evolucao("apagado")).tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
    }

    @Test
    void falhaDaAtualizacaoCriaTarefaNoProjetoDoModulo() {
        when(agent.chat(anyString(), anyString(), any(), anyString())).thenReturn("Pronto, atualizei!"); // mas o README não mudou
        var r = rodar(evolucao("chat-agente"));
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, r.tipo());
        var in = ArgumentCaptor.forClass(TarefaService.TarefaInput.class);
        verify(tarefas).criar(in.capture());
        assertEquals(10L, in.getValue().squadId());
        assertEquals(20L, in.getValue().projetoId());
        assertEquals(README, in.getValue().link());
        assertTrue(r.texto().contains("#7"));
    }

    @Test
    void erroOuAvisoDoAgenteTambemViraTarefa() {
        when(agent.chat(anyString(), anyString(), any(), anyString())).thenReturn("⚠️ Você ainda não tem uma chave de API");
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, rodar(evolucao("chat-agente")).tipo());
        reset(tarefas);
        when(tarefas.listarProjetos(null, false)).thenAnswer(i -> projetos);
        when(tarefas.criar(any())).thenReturn(mock(Tarefa.class));
        when(agent.chat(anyString(), anyString(), any(), anyString())).thenThrow(new IllegalStateException("fora do ar"));
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, rodar(evolucao("chat-agente")).tipo());
    }

    @Test
    void semTimeNoBoardAvisaSemQuebrar() {
        squads.clear();
        projetos.clear();
        var r = rodar(evolucao(null));
        assertEquals(DocAgenteAtualizacao.Tipo.SEM_DESTINO, r.tipo());
        verify(tarefas, never()).criar(any());
    }

    @Test
    void squadMaisProximoDaPastaVence() {
        Squad geral = mock(Squad.class);
        when(geral.getPasta()).thenReturn(AreaAgente.RAIZ);
        squads.add(0, geral);
        assertEquals(PASTA, atualizacao.squadDaPasta(PASTA).orElseThrow().getPasta());
        squads.remove(1);
        assertEquals(AreaAgente.RAIZ, atualizacao.squadDaPasta(PASTA).orElseThrow().getPasta());
    }

    @Test
    void semAAreaNadaAcontece() {
        pastasDocs.clear();
        assertEquals(DocAgenteAtualizacao.Tipo.DESATIVADO, rodar(evolucao("chat-agente")).tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
        verify(tarefas, never()).criar(any());
    }

    @Test
    void usaAAreaDoDonoDoPedidoENaoDeOutro() {
        // o Beto não tem a área (a do Ana não vaza para ele): nada acontece nem cria tarefa
        var doBeto = new DocAgenteAtualizacao.Evolucao("beto@x.com", UUID.randomUUID(), "X", "agente/x-123456", "chat-agente", "r");
        assertEquals(DocAgenteAtualizacao.Tipo.DESATIVADO, rodar(doBeto).tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
        verify(tarefas, never()).criar(any());
        // com a própria área, o Beto também não enxerga o módulo da Ana: vira tarefa
        pastasPorDono.put("beto@x.com", new ArrayList<>(List.of(AreaAgente.RAIZ, PASTA, PASTA + "/projects")));
        assertEquals(DocAgenteAtualizacao.Tipo.TAREFA_CRIADA, rodar(doBeto).tipo());
        verify(agent, never()).chat(anyString(), anyString(), any(), anyString());
    }
}
