package com.geomis.tarefas;

import com.geomis.docs.DocNode;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import com.geomis.docs.DocsMoved;
import com.geomis.lembretes.Lembrete;
import com.geomis.lembretes.LembreteRepository;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Renomear/mover pasta ou arquivo: os mesmos registros do board acompanham o caminho novo (REGRAS.md 14.2). */
class BoardRelinkTest {
    final List<Empresa> empresas = new ArrayList<>();
    final List<Squad> squads = new ArrayList<>();
    final List<Projeto> projetos = new ArrayList<>();
    final List<Tarefa> tarefas = new ArrayList<>();
    final List<Lembrete> lembretes = new ArrayList<>();
    BoardRelink relink;

    long seq = 1;

    <T> T id(T e) {
        ReflectionTestUtils.setField(e, "id", seq++);
        return e;
    }

    @BeforeEach
    void setUp() {
        EmpresaRepository er = mock(EmpresaRepository.class);
        SquadRepository sr = mock(SquadRepository.class);
        ProjetoRepository pr = mock(ProjetoRepository.class);
        TarefaRepository tr = mock(TarefaRepository.class);
        LembreteRepository lr = mock(LembreteRepository.class);
        when(er.findAll()).thenAnswer(i -> List.copyOf(empresas));
        when(er.existsBySlugAndIdNot(anyString(), anyLong())).thenAnswer(i ->
                empresas.stream().anyMatch(e -> e.getSlug().equals(i.getArgument(0)) && !e.getId().equals(i.getArgument(1))));
        when(sr.findByPastaIsNotNull()).thenAnswer(i -> squads.stream().filter(s -> s.getPasta() != null).toList());
        when(sr.existsBySlugAndIdNot(anyString(), anyLong())).thenAnswer(i ->
                squads.stream().anyMatch(s -> s.getSlug().equals(i.getArgument(0)) && !s.getId().equals(i.getArgument(1))));
        when(pr.findByPastaIsNotNull()).thenAnswer(i -> projetos.stream().filter(p -> p.getPasta() != null).toList());
        when(pr.findAll()).thenAnswer(i -> List.copyOf(projetos));
        when(pr.existsBySquadIdAndSlugAndIdNot(anyLong(), anyString(), anyLong())).thenAnswer(i ->
                projetos.stream().anyMatch(p -> p.getSquadId().equals(i.getArgument(0)) && p.getSlug().equals(i.getArgument(1))
                        && !p.getId().equals(i.getArgument(2))));
        when(tr.findAll()).thenAnswer(i -> List.copyOf(tarefas));
        when(lr.findAll()).thenAnswer(i -> List.copyOf(lembretes));
        relink = new BoardRelink(er, sr, pr, tr, lr);

        // GAC organizada: time guardian com 1 projeto; time avulso "Geral" em Outra
        empresas.add(id(new Empresa("gac", "GAC", "GAC")));
        squads.add(id(Squad.daPasta("guardian", "guardian", empresas.get(0).getId(), "GAC/guardian")));
        projetos.add(id(Projeto.daPasta(squads.get(0).getId(), "site", "site", "GAC/guardian/projects/site/README.md",
                "GAC/guardian/projects/site")));
        empresas.add(id(new Empresa("outra", "Outra", "Outra")));
        squads.add(id(Squad.daPasta("geral", "Geral", empresas.get(1).getId(), "Outra")));

        tarefas.add(tarefa(squads.get(0), projetos.get(0), "GAC/guardian/projects/site/README.md", "FAZENDO"));
        tarefas.add(tarefa(squads.get(0), null, "GAC/guardian/dailies/2026-12-11-daily.md", "FEITO"));
        tarefas.add(tarefa(squads.get(1), null, "https://exemplo.com/GAC/guardian", "A_FAZER"));
        tarefas.add(tarefa(squads.get(1), null, "GAC2/guardian/x.md", "A_FAZER"));
        lembretes.add(lembrete("GAC/guardian/projects/site/reunioes/2026-12-01-kickoff.md"));
        lembretes.add(lembrete("Outra/notas.md"));
    }

    Tarefa tarefa(Squad s, Projeto p, String link, String status) {
        Tarefa t = new Tarefa(s.getId());
        t.editar(s.getId(), p == null ? null : p.getId(), "t", null, "MEDIA", List.of(), link);
        t.mudarStatus(status, null);
        return id(t);
    }

    Lembrete lembrete(String ctx) {
        Lembrete l = new Lembrete("l");
        ReflectionTestUtils.setField(l, "contextoMd", ctx);
        return id(l);
    }

    @Test
    void renomearTimeMantemIdsTarefasELinks() {
        Long squadId = squads.get(0).getId();
        Long projetoId = projetos.get(0).getId();
        var r = relink.religar("GAC/guardian", "GAC/guardiao");

        assertEquals(1, squads.stream().filter(s -> s.getPasta().startsWith("GAC")).count());
        Squad s = squads.get(0);
        assertEquals(squadId, s.getId());
        assertEquals("GAC/guardiao", s.getPasta());
        assertEquals("guardiao", s.getNome());
        assertEquals("guardiao", s.getSlug());
        Projeto p = projetos.get(0);
        assertEquals(projetoId, p.getId());
        assertEquals(squadId, p.getSquadId());
        assertEquals("GAC/guardiao/projects/site", p.getPasta());
        assertEquals("GAC/guardiao/projects/site/README.md", p.getContextoMd());
        assertEquals("GAC/guardiao/projects/site/README.md", tarefas.get(0).getLink());
        assertEquals("GAC/guardiao/dailies/2026-12-11-daily.md", tarefas.get(1).getLink());
        assertEquals("https://exemplo.com/GAC/guardian", tarefas.get(2).getLink());
        assertEquals("GAC2/guardian/x.md", tarefas.get(3).getLink());
        assertEquals("FAZENDO", tarefas.get(0).getStatus());
        assertEquals("FEITO", tarefas.get(1).getStatus());
        assertEquals(squadId, tarefas.get(0).getSquadId());
        assertEquals(projetoId, tarefas.get(0).getProjetoId());
        assertEquals("GAC/guardiao/projects/site/reunioes/2026-12-01-kickoff.md", lembretes.get(0).getContextoMd());
        assertEquals("Outra/notas.md", lembretes.get(1).getContextoMd());
        assertEquals(new BoardRelink.Resultado(0, 1, 1, 2, 1), r);
    }

    @Test
    void renomearProjetoMantemId() {
        Long projetoId = projetos.get(0).getId();
        relink.religar("GAC/guardian/projects/site", "GAC/guardian/projects/portal");
        Projeto p = projetos.get(0);
        assertEquals(projetoId, p.getId());
        assertEquals("portal", p.getNome());
        assertEquals("portal", p.getSlug());
        assertEquals("GAC/guardian/projects/portal/README.md", p.getContextoMd());
        assertEquals("GAC/guardian/projects/portal/README.md", tarefas.get(0).getLink());
        assertEquals("GAC/guardian/dailies/2026-12-11-daily.md", tarefas.get(1).getLink());
        assertEquals("guardian", squads.get(0).getSlug());
    }

    @Test
    void renomearEmpresaAcompanhaTimesProjetosENome() {
        relink.religar("GAC", "Geomis");
        Empresa e = empresas.get(0);
        assertEquals("Geomis", e.getPasta());
        assertEquals("Geomis", e.getNome());
        assertEquals("geomis", e.getSlug());
        assertEquals("Geomis/guardian", squads.get(0).getPasta());
        assertEquals("guardian", squads.get(0).getSlug());
        assertEquals("Geomis/guardian/projects/site", projetos.get(0).getPasta());
        assertEquals("Geomis/guardian/projects/site/README.md", tarefas.get(0).getLink());
        assertEquals("Geomis/guardian/projects/site/reunioes/2026-12-01-kickoff.md", lembretes.get(0).getContextoMd());
        assertEquals(2, tarefas.stream().filter(t -> t.getLink().startsWith("Geomis/")).count());
    }

    @Test
    void renomearEmpresaAvulsaMantemNomeGeralDoTime() {
        Long squadId = squads.get(1).getId();
        relink.religar("Outra", "Nova");
        assertEquals(squadId, squads.get(1).getId());
        assertEquals("Nova", squads.get(1).getPasta());
        assertEquals("Geral", squads.get(1).getNome());
        assertEquals("geral", squads.get(1).getSlug());
        assertEquals("Nova/notas.md", lembretes.get(1).getContextoMd());
    }

    @Test
    void renomearArquivoSoltoAtualizaLinkEContexto() {
        var r = relink.religar("GAC/guardian/dailies/2026-12-11-daily.md", "GAC/guardian/dailies/2026-12-12-daily.md");
        assertEquals("GAC/guardian/dailies/2026-12-12-daily.md", tarefas.get(1).getLink());
        assertEquals("GAC/guardian/projects/site/README.md", tarefas.get(0).getLink());
        assertEquals("GAC/guardian", squads.get(0).getPasta());
        assertEquals(new BoardRelink.Resultado(0, 0, 0, 1, 0), r);

        relink.religar("Outra/notas.md", "Outra/anotacoes.md");
        assertEquals("Outra/anotacoes.md", lembretes.get(1).getContextoMd());
    }

    @Test
    void renomearArquivoReadmeDoProjetoAtualizaContextoDoProjeto() {
        relink.religar("GAC/guardian/projects/site/README.md", "GAC/guardian/projects/site/LEIAME.md");
        assertEquals("GAC/guardian/projects/site/LEIAME.md", projetos.get(0).getContextoMd());
        assertEquals("GAC/guardian/projects/site", projetos.get(0).getPasta());
    }

    @Test
    void timeArquivadoNoDestinoNaoDuplicaPasta() {
        Squad velho = id(Squad.daPasta("novo", "novo", empresas.get(0).getId(), "GAC/novo"));
        velho.ausente();
        squads.add(velho);
        relink.religar("GAC/guardian", "GAC/novo");
        assertNull(velho.getPasta());
        assertEquals("GAC/novo", squads.get(0).getPasta());
        assertEquals("novo-2", squads.get(0).getSlug()); // "novo" ainda é do registro antigo
    }

    @Test
    void slugEmUsoRecebeSufixo() {
        squads.add(id(new Squad("guardiao", "outro", 0)));
        relink.religar("GAC/guardian", "GAC/guardiao");
        assertEquals("guardiao-2", squads.get(0).getSlug());
        assertEquals("guardiao", squads.get(0).getNome());
    }

    @Test
    void moverPeloDocServiceReligaNaMesmaChamada() {
        // DocService de verdade sobre um repositório em memória; o evento vai direto para o BoardRelink
        Map<String, DocNode> nos = new LinkedHashMap<>();
        for (String f : List.of("GAC", "GAC/guardian")) nos.put(f, new DocNode(f, true));
        nos.put("GAC/guardian/a.md", new DocNode("GAC/guardian/a.md", false));
        DocNodeRepository repo = mock(DocNodeRepository.class);
        when(repo.existsByPath(anyString())).thenAnswer(i -> nos.values().stream().anyMatch(n -> n.getPath().equals(i.getArgument(0))));
        when(repo.findByPath(anyString())).thenAnswer(i -> nos.values().stream().filter(n -> n.getPath().equals(i.getArgument(0))).findFirst());
        when(repo.subtree(anyString())).thenAnswer(i -> {
            String p = i.getArgument(0);
            return nos.values().stream().filter(n -> n.getPath().equals(p) || n.getPath().startsWith(p + "/")).toList();
        });
        when(repo.save(any())).thenAnswer(i -> { DocNode n = i.getArgument(0); nos.put(n.getPath(), n); return n; });
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        DocService docs = new DocService(repo, events, mock(com.geomis.docs.DocVersaoRepository.class));

        Atual.como("dono@teste.com", () -> docs.move("GAC/guardian", "GAC/guardiao"));

        ArgumentCaptor<Object> ev = ArgumentCaptor.forClass(Object.class);
        verify(events, atLeastOnce()).publishEvent(ev.capture());
        DocsMoved moved = ev.getAllValues().stream().filter(DocsMoved.class::isInstance).map(DocsMoved.class::cast).findFirst().orElseThrow();
        assertEquals("GAC/guardian", moved.from());
        assertEquals("GAC/guardiao", moved.to());
        relink.onMoved(moved);
        assertEquals("GAC/guardiao", squads.get(0).getPasta());
        assertTrue(nos.values().stream().anyMatch(n -> n.getPath().equals("GAC/guardiao/a.md")));
    }
}
