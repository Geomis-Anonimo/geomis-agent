package com.geomis.docs;

import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Área geomis/agente (REGRAS.md 15.3): criada por dono, travada para o dono, só o agente grava README, versões e restauração. */
class DocServiceAreaTest {
    static final String ANA = "ana@x.com";
    static final String BETO = "beto@x.com";
    static final String README = AreaAgente.PROJETOS + "/chat-agente/README.md";

    /** doc_node por dono (o @TenantId faz isso no banco). */
    final Map<String, List<DocNode>> nos = new HashMap<>();
    final Map<String, List<DocVersao>> versoes = new HashMap<>();
    final Map<String, String> config = new HashMap<>();
    final List<Object> eventos = new ArrayList<>();
    DocService docs;
    AreaAgenteService area;

    /** Nós do dono atual, por caminho (recalculado: mover troca o caminho dentro do nó). */
    Map<String, DocNode> meus() {
        return idx(Atual.tenant());
    }

    Map<String, DocNode> idx(String dono) {
        Map<String, DocNode> m = new LinkedHashMap<>();
        for (DocNode n : nos.getOrDefault(dono, List.of())) m.put(n.getPath(), n);
        return m;
    }

    @BeforeEach
    void setUp() {
        DocNodeRepository repo = mock(DocNodeRepository.class);
        when(repo.existsByPath(anyString())).thenAnswer(i -> meus().containsKey(i.getArgument(0)));
        when(repo.findByPath(anyString())).thenAnswer(i -> Optional.ofNullable(meus().get(i.<String>getArgument(0))));
        when(repo.subtree(anyString())).thenAnswer(i -> {
            String p = i.getArgument(0);
            return meus().values().stream().filter(n -> n.getPath().equals(p) || n.getPath().startsWith(p + "/")).toList();
        });
        when(repo.save(any())).thenAnswer(i -> {
            DocNode n = i.getArgument(0);
            if (n.getId() == null) org.springframework.test.util.ReflectionTestUtils.setField(n, "id", (long) nos.values().stream().mapToInt(List::size).sum() + 1);
            List<DocNode> l = nos.computeIfAbsent(Atual.tenant(), k -> new ArrayList<>());
            if (!l.contains(n)) l.add(n);
            return n;
        });
        when(repo.owners()).thenAnswer(i -> new ArrayList<>(nos.keySet()));
        // mover troca o path dentro do nó: reindexa
        DocVersaoRepository vr = mock(DocVersaoRepository.class);
        when(vr.save(any())).thenAnswer(i -> {
            DocVersao v = i.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(v, "id", (long) versoes.values().stream().mapToInt(List::size).sum() + 1);
            versoes.computeIfAbsent(Atual.tenant(), k -> new ArrayList<>()).add(v);
            return v;
        });
        when(vr.findByPathOrderByIdDesc(anyString())).thenAnswer(i -> versoes.getOrDefault(Atual.tenant(), List.of()).stream()
                .filter(v -> v.getPath().equals(i.getArgument(0))).sorted(Comparator.comparing(DocVersao::getId).reversed()).toList());
        when(vr.findByIdAndPath(anyLong(), anyString())).thenAnswer(i -> versoes.getOrDefault(Atual.tenant(), List.of()).stream()
                .filter(v -> v.getId().equals(i.getArgument(0)) && v.getPath().equals(i.getArgument(1))).findFirst());
        ApplicationEventPublisher ev = eventos::add;
        docs = new DocService(repo, ev, vr);
        SettingsService settings = mock(SettingsService.class);
        when(settings.get(anyString())).thenAnswer(i -> Optional.ofNullable(config.get(Atual.tenant() + ":" + i.getArgument(0))).filter(v -> !v.isBlank()));
        doAnswer(i -> { config.put(Atual.tenant() + ":" + i.getArgument(0), i.getArgument(1)); return null; }).when(settings).set(anyString(), anyString());
        area = new AreaAgenteService(docs, repo, settings);
    }

    @Test
    void areaNasceParaCadaDonoComIndiceEModulos() {
        Atual.como(ANA, () -> area.garantir());
        assertTrue(idx(ANA).get(AreaAgente.AREA).isFolder());
        assertFalse(idx(ANA).get(AreaAgente.INDICE).isFolder());
        assertTrue(idx(ANA).containsKey(AreaAgente.PROJETOS + "/chat-agente/README.md"));
        assertTrue(idx(ANA).containsKey(AreaAgente.PROJETOS + "/evolucao-codigo/README.md"));
        assertTrue(idx(ANA).get(README).getContent().contains("## Estado atual"));
        assertFalse(eventos.isEmpty(), "avisa o board para criar a empresa, o time e os projetos");
        assertTrue(idx(BETO).isEmpty(), "o Beto não ganhou nada ainda");
        Atual.como(BETO, () -> area.garantir());
        assertEquals(idx(ANA).keySet(), idx(BETO).keySet());
        assertNotSame(idx(ANA).get(README), idx(BETO).get(README));
    }

    @Test
    void garantirNaoSobrescreveOQueJaExiste() {
        Atual.como(ANA, () -> {
            area.garantir();
            docs.writeAgente(README, "# meu\n## Estado atual\nfeito\n");
            area.garantir();
            assertEquals("# meu\n## Estado atual\nfeito\n", idx(ANA).get(README).getContent());
        });
    }

    @Test
    void donoNaoEditaCriaMoveNemApagaNaArea() {
        Atual.como(ANA, () -> {
            area.garantir();
            assertThrows(BusinessException.class, () -> docs.write(README, "x"));
            assertThrows(BusinessException.class, () -> docs.write(AreaAgente.AREA + "/novo.md", "x"));
            assertThrows(BusinessException.class, () -> docs.mkdir(AreaAgente.PROJETOS + "/novo"));
            assertThrows(BusinessException.class, () -> docs.delete(README));
            assertThrows(BusinessException.class, () -> docs.delete(AreaAgente.RAIZ));
            assertThrows(BusinessException.class, () -> docs.move(README, "outro/README.md"));
            assertThrows(BusinessException.class, () -> docs.move(AreaAgente.AREA, "agente"));
            docs.write("meu/arquivo.md", "oi");
            assertThrows(BusinessException.class, () -> docs.move("meu", "geomis/meu"));
            assertThrows(BusinessException.class, () -> docs.move("meu/arquivo.md", AreaAgente.AREA + "/projects/x/README.md"));
            var r = docs.importBatch(List.of(new DocService.ImportFile("geomis/agente/README.md", "x")), null);
            assertEquals(0, r.created() + r.updated());
            assertEquals(1, r.skipped().size());
        });
        assertFalse(idx(ANA).get(README).getContent().equals("x"));
    }

    @Test
    void nomeGeomisEReservadoNaRaiz() {
        Atual.como(BETO, () -> {
            assertThrows(BusinessException.class, () -> docs.mkdir("geomis"));
            assertThrows(BusinessException.class, () -> docs.mkdir("Geomis"));
            assertThrows(BusinessException.class, () -> docs.write("geomis/nota.md", "x"));
            docs.write("outro/a.md", "x");
            assertThrows(BusinessException.class, () -> docs.move("outro", "geomis"));
            assertThrows(BusinessException.class, () -> docs.move("outro/a.md", "GEOMIS/a.md"));
            docs.write("empresa-geomis/a.md", "x"); // só a raiz com esse nome exato é reservada
        });
    }

    @Test
    void agenteSoGravaReadmeNaAreaEMoverApagarSaoRecusados() {
        Atual.como(ANA, () -> {
            area.garantir();
            docs.writeAgente(README, "novo");
            docs.writeAgente(AreaAgente.PROJETOS + "/tarefas/README.md", "# tarefas"); // módulo novo
            assertTrue(idx(ANA).containsKey(AreaAgente.PROJETOS + "/tarefas/README.md"));
            assertThrows(BusinessException.class, () -> docs.writeAgente(AreaAgente.AREA + "/outro.md", "x"));
            assertThrows(BusinessException.class, () -> docs.writeAgente(AreaAgente.PROJETOS + "/Mod Ruim/README.md", "x"));
            assertThrows(BusinessException.class, () -> docs.writeAgente(AreaAgente.PROJETOS + "/tarefas/anexo.md", "x"));
            assertThrows(BusinessException.class, () -> docs.writeAgente("Geomis/agente/README.md", "x"));
            assertThrows(BusinessException.class, () -> docs.move(README, AreaAgente.PROJETOS + "/x/README.md"));
            assertThrows(BusinessException.class, () -> docs.delete(README));
            docs.writeAgente("empresa/ata.md", "fora da área segue igual"); // fora da reserva o agente grava como sempre
        });
    }

    @Test
    void historicoDeVersoesERestauracao() {
        Atual.como(ANA, () -> {
            area.garantir();
            docs.writeAgente(README, "v1");
            docs.writeAgente(README, "v2");
            docs.writeAgente(README, "v2"); // igual: não gera versão
            docs.writeAgente(README, "v3");
            var lista = docs.versoes(README);
            assertEquals(3, lista.size(), "modelo + v1 + v2");
            Long idV1 = lista.get(1).id();
            assertEquals("v3", idx(ANA).get(README).getContent());
            docs.restaurar(README, idV1);
            assertEquals("v1", idx(ANA).get(README).getContent());
            assertEquals(4, docs.versoes(README).size(), "o v3 atual virou versão");
            assertThrows(BusinessException.class, () -> docs.restaurar(README, 9999L));
        });
        Atual.como(BETO, () -> {
            area.garantir();
            assertTrue(docs.versoes(README).isEmpty(), "versões do Ana não aparecem para o Beto");
            assertThrows(BusinessException.class, () -> docs.restaurar(README, 1L));
        });
    }

    @Test
    void migraAPastaDaRodada1ParaAArea() {
        Atual.como(ANA, () -> {
            docs.write("empresa/agente/README.md", "# índice do dono");
            docs.write("empresa/agente/projects/chat-agente/README.md", "# chat do dono");
            config.put(ANA + ":" + AreaAgenteService.CHAVE_ANTIGA, "empresa/agente");
            area.garantir();
        });
        var d = idx(ANA);
        assertEquals("# índice do dono", d.get(AreaAgente.INDICE).getContent());
        assertEquals("# chat do dono", d.get(README).getContent());
        assertFalse(d.containsKey("empresa/agente/README.md"));
        assertFalse(d.containsKey(AreaAgente.PROJETOS + "/evolucao-codigo/README.md"), "migração não semeia módulos extras");
        assertEquals("", config.get(ANA + ":" + AreaAgenteService.CHAVE_ANTIGA));
        assertTrue(eventos.stream().anyMatch(e -> e instanceof DocsMoved m && m.from().equals("empresa/agente") && m.to().equals(AreaAgente.AREA)),
                "time, projetos, tarefas e lembretes acompanham pelo mesmo fluxo do mover");
    }
}
