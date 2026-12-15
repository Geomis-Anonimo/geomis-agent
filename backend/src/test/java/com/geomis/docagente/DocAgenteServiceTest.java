package com.geomis.docagente;

import com.geomis.common.BusinessException;
import com.geomis.docs.AreaAgente;
import com.geomis.docs.AreaAgenteService;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocNode;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Documentação do agente (REGRAS.md 15.3): índice e regra no prompt, módulos das subpastas, isolamento por dono. */
class DocAgenteServiceTest {
    static final String PASTA = AreaAgente.AREA;

    final Map<String, List<String>> pastas = new HashMap<>();
    final Map<String, String> conteudos = new HashMap<>();
    DocAgenteService service;

    @BeforeEach
    void preparar() {
        DocNodeRepository nodes = mock(DocNodeRepository.class);
        when(nodes.findByPath(anyString())).thenAnswer(i -> {
            String p = i.getArgument(0);
            return pastas.getOrDefault(Atual.tenant(), List.of()).contains(p) ? Optional.of(new DocNode(p, true)) : Optional.empty();
        });
        DocService docs = mock(DocService.class);
        when(docs.tree()).thenAnswer(i -> pastas.getOrDefault(Atual.tenant(), List.of()).stream()
                .map(p -> new DocEntry(p, true, 0, null)).toList());
        when(docs.read(anyString())).thenAnswer(i -> {
            String c = conteudos.get(Atual.tenant() + ":" + i.getArgument(0));
            if (c == null) throw new BusinessException("não existe");
            DocNode n = new DocNode(i.getArgument(0), false);
            n.setContent(c);
            return n;
        });
        service = new DocAgenteService(nodes, docs, mock(AreaAgenteService.class));
    }

    @Test
    void semAAreaNadaEAtivado() {
        Atual.como("ana@x.com", () -> {
            assertTrue(service.pasta().isEmpty());
            assertTrue(service.regraDoPrompt().isEmpty());
            assertFalse(service.estado().ativo());
            assertTrue(service.modulos().isEmpty());
        });
    }

    @Test
    void comAAreaARegraELevaOIndiceNoPrompt() {
        pastas.put("ana@x.com", List.of(AreaAgente.RAIZ, PASTA, PASTA + "/projects", PASTA + "/projects/chat-agente", PASTA + "/projects/tarefas"));
        conteudos.put("ana@x.com:" + PASTA + "/projects/chat-agente/README.md",
                "# Chat\n\n## O que faz hoje\n\nConversa com o **Geomis** e usa ferramentas.\n\n## Regras\n- x\n");
        Atual.como("ana@x.com", () -> {
            String regra = service.regraDoPrompt().orElseThrow();
            assertTrue(regra.contains("chat-agente — Conversa com o Geomis e usa ferramentas. — " + PASTA + "/projects/chat-agente/README.md"));
            assertTrue(regra.contains("tarefas — (sem README ainda) — " + PASTA + "/projects/tarefas/README.md"));
            assertTrue(regra.contains("leia o README dele com geomis__ler_doc"));
            assertTrue(regra.contains("Estado atual") && regra.contains("Histórico"));
            assertTrue(regra.contains("preserve o que o dono escreveu"));
            assertTrue(regra.contains(PASTA + "/README.md"));
            assertTrue(regra.contains("mover_doc e apagar_doc são recusados"));
            assertTrue(regra.contains("geomis__restaurar_doc"));
            assertFalse(regra.contains("Conversa com o **Geomis**"), "só o resumo de uma linha, não o README");
        });
    }

    @Test
    void modulosSaemDasSubpastasDeProjects() {
        pastas.put("ana@x.com", List.of(PASTA, PASTA + "/projects", PASTA + "/projects/tarefas", PASTA + "/projects/chat-agente",
                PASTA + "/projects/chat-agente/anexos", PASTA + "/dailies", "outra/projects/x"));
        Atual.como("ana@x.com", () -> assertEquals(List.of("chat-agente", "tarefas"), service.modulos()));
    }

    @Test
    void resumoPegaAPrimeiraLinhaDeOQueFazHoje() {
        assertEquals("Faz X.", DocAgenteService.resumo("# T\ntexto solto\n## O que faz hoje\n- Faz X.\n"));
        assertEquals("texto solto", DocAgenteService.resumo("# T\ntexto solto\n## Regras\n- a\n"));
        assertEquals("", DocAgenteService.resumo("## O que faz hoje\n(a descrever)\n## Regras\n- a"));
        assertEquals(DocAgenteService.MAX_RESUMO_LINHA, DocAgenteService.resumo("## O que faz hoje\n" + "a".repeat(500)).length());
    }

    @Test
    void cadaDonoVeSoAPropriaArea() {
        pastas.put("ana@x.com", List.of(PASTA, PASTA + "/projects", PASTA + "/projects/tarefas"));
        Atual.como("beto@x.com", () -> {
            assertTrue(service.pasta().isEmpty());
            assertTrue(service.regraDoPrompt().isEmpty());
            assertTrue(service.modulos().isEmpty());
        });
        Atual.como("ana@x.com", () -> assertEquals(List.of("tarefas"), service.modulos()));
    }
}
