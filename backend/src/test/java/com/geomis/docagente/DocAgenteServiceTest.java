package com.geomis.docagente;

import com.geomis.common.BusinessException;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocNode;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import com.geomis.settings.SettingsService;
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

/** Documentação do agente (REGRAS.md 15.3): regra do prompt só com a pasta, módulos das subpastas, isolamento por dono. */
class DocAgenteServiceTest {
    static final String PASTA = "empresa/agente";

    /** Configuração e pastas de cada dono, lidas pelo usuário atual (como o @TenantId faz no banco). */
    final Map<String, Map<String, String>> config = new HashMap<>();
    final Map<String, List<String>> pastas = new HashMap<>();
    DocAgenteService service;

    @BeforeEach
    void preparar() {
        SettingsService settings = mock(SettingsService.class);
        when(settings.get(anyString())).thenAnswer(i -> Optional.ofNullable(config.getOrDefault(Atual.tenant(), Map.of()).get(i.getArgument(0)))
                .filter(v -> !v.isBlank()));
        doAnswer(i -> { config.computeIfAbsent(Atual.tenant(), k -> new HashMap<>()).put(i.getArgument(0), i.getArgument(1)); return null; })
                .when(settings).set(anyString(), anyString());
        DocNodeRepository nodes = mock(DocNodeRepository.class);
        when(nodes.findByPath(anyString())).thenAnswer(i -> {
            String p = i.getArgument(0);
            return pastas.getOrDefault(Atual.tenant(), List.of()).contains(p) ? Optional.of(new DocNode(p, true)) : Optional.empty();
        });
        DocService docs = mock(DocService.class);
        when(docs.tree()).thenAnswer(i -> pastas.getOrDefault(Atual.tenant(), List.of()).stream()
                .map(p -> new DocEntry(p, true, 0, null)).toList());
        service = new DocAgenteService(settings, nodes, docs);
    }

    @Test
    void semConfiguracaoNadaEAtivado() {
        Atual.como("ana@x.com", () -> {
            assertTrue(service.pasta().isEmpty());
            assertTrue(service.regraDoPrompt().isEmpty());
            assertFalse(service.estado().ativo());
            assertTrue(service.modulos().isEmpty());
        });
    }

    @Test
    void pastaConfiguradaMasInexistenteNaoAtivaENaoQuebra() {
        Atual.como("ana@x.com", () -> {
            service.salvar(PASTA);
            assertEquals(PASTA, service.estado().pasta());
            assertFalse(service.estado().ativo());
            assertTrue(service.regraDoPrompt().isEmpty());
            assertTrue(service.modulos().isEmpty());
        });
    }

    @Test
    void comPastaExistenteARegraEntraNoPrompt() {
        pastas.put("ana@x.com", List.of("empresa", PASTA, PASTA + "/projects"));
        Atual.como("ana@x.com", () -> {
            service.salvar(" " + PASTA + "/ ");
            String regra = service.regraDoPrompt().orElseThrow();
            assertTrue(regra.contains(PASTA + "/projects/<modulo>/README.md"));
            assertTrue(regra.contains("Estado atual") && regra.contains("Histórico"));
            assertTrue(regra.contains("preserve o que o dono escreveu"));
            assertTrue(regra.contains(PASTA + "/README.md"));
        });
    }

    @Test
    void modulosSaemDasSubpastasDeProjects() {
        pastas.put("ana@x.com", List.of(PASTA, PASTA + "/projects", PASTA + "/projects/tarefas", PASTA + "/projects/chat-agente",
                PASTA + "/projects/chat-agente/anexos", PASTA + "/dailies", "outra/projects/x"));
        Atual.como("ana@x.com", () -> {
            service.salvar(PASTA);
            assertEquals(List.of("chat-agente", "tarefas"), service.modulos());
        });
    }

    @Test
    void cadaDonoVeSoAPropriaConfiguracao() {
        pastas.put("ana@x.com", List.of(PASTA, PASTA + "/projects", PASTA + "/projects/tarefas"));
        pastas.put("beto@x.com", List.of(PASTA)); // a pasta existe para o Beto, mas ele não configurou
        Atual.como("ana@x.com", () -> service.salvar(PASTA));
        Atual.como("beto@x.com", () -> {
            assertTrue(service.pasta().isEmpty());
            assertTrue(service.regraDoPrompt().isEmpty());
            assertTrue(service.modulos().isEmpty());
        });
        Atual.como("ana@x.com", () -> assertTrue(service.regraDoPrompt().isPresent()));
        // a configuração da Ana não ativa nada para quem não tem a pasta
        pastas.remove("ana@x.com");
        Atual.como("ana@x.com", () -> assertTrue(service.regraDoPrompt().isEmpty()));
    }

    @Test
    void vazioDesligaECaminhoRuimERecusado() {
        pastas.put("ana@x.com", List.of(PASTA));
        Atual.como("ana@x.com", () -> {
            service.salvar(PASTA);
            assertTrue(service.estado().ativo());
            service.salvar("  ");
            assertFalse(service.estado().ativo());
            assertEquals("", service.estado().pasta());
            assertThrows(BusinessException.class, () -> service.salvar("../fora"));
        });
    }
}
