package com.geomis.tarefas;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Supplier;

/** Board de tarefas migrado da API antiga. Volume pessoal: filtros em memória são suficientes. */
@Service
public class TarefaService {

    public record SquadInput(String slug, String nome, Integer ordem, Boolean arquivado) {}
    public record ProjetoInput(Long squadId, String slug, String nome, String descricao, String contextoMd, Boolean arquivado) {}
    public record TarefaInput(Long squadId, Long projetoId, String titulo, String descricao, String status,
                              String prioridade, List<String> tags, String link, String motivoBloqueio) {}
    public record Filtro(Long squadId, Long projetoId, List<String> status, String prioridade, String tag, String busca,
                         OffsetDateTime concluidasDesde) {}

    private final SquadRepository squads;
    private final ProjetoRepository projetos;
    private final TarefaRepository tarefas;

    public TarefaService(SquadRepository squads, ProjetoRepository projetos, TarefaRepository tarefas) {
        this.squads = squads;
        this.projetos = projetos;
        this.tarefas = tarefas;
    }

    // ---------- squads ----------

    public List<Squad> listarSquads(boolean incluirArquivados) {
        return squads.findAllByOrderByOrdemAscNomeAsc().stream().filter(s -> incluirArquivados || !s.isArquivado()).toList();
    }

    @Transactional
    public Squad salvarSquad(Long id, SquadInput in) {
        String slug = regra(() -> TarefaRegras.slug(in.slug()));
        String nome = texto(in.nome(), 120, "nome");
        if (id == null ? squads.existsBySlug(slug) : squads.existsBySlugAndIdNot(slug, id)) {
            throw new BusinessException(HttpStatus.CONFLICT, "Já existe um squad com o slug " + slug + ".");
        }
        if (id == null && squads.findAllByOrderByOrdemAscNomeAsc().stream().anyMatch(x -> x.getNome().equalsIgnoreCase(nome))) {
            throw new BusinessException(HttpStatus.CONFLICT, "Já existe um squad com o nome " + nome + ". Use o que já existe em vez de criar outro.");
        }
        Squad s = id == null ? new Squad(slug, nome, in.ordem() == null ? 0 : in.ordem()) : squad(id);
        s.editar(slug, nome, in.ordem() == null ? s.getOrdem() : in.ordem(), Boolean.TRUE.equals(in.arquivado()));
        return squads.save(s);
    }

    @Transactional
    public void removerSquad(long id) {
        Squad s = squad(id);
        if (com.geomis.docs.AreaAgente.reservado(s.getPasta())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "O time da pasta Sistema é mantido pelo agente e não pode ser apagado.");
        }
        if (projetos.existsBySquadId(id) || tarefas.existsBySquadId(id)) {
            throw new BusinessException(HttpStatus.CONFLICT, "O squad tem projetos ou tarefas. Arquive ou mova antes.");
        }
        squads.delete(s);
    }

    // ---------- projetos ----------

    public List<Projeto> listarProjetos(Long squadId, boolean incluirArquivados) {
        List<Projeto> base = squadId == null ? projetos.findAllByOrderByNomeAsc() : projetos.findBySquadIdOrderByNomeAsc(squadId);
        return base.stream().filter(p -> incluirArquivados || !p.isArquivado()).toList();
    }

    @Transactional
    public Projeto salvarProjeto(Long id, ProjetoInput in) {
        if (in.squadId() == null) throw new BusinessException("Informe o squadId.");
        Squad s = squad(in.squadId());
        if (id == null && s.isArquivado()) throw new BusinessException("Squad arquivado não aceita projetos novos.");
        String slug = regra(() -> TarefaRegras.slug(in.slug()));
        if (id == null ? projetos.existsBySquadIdAndSlug(s.getId(), slug) : projetos.existsBySquadIdAndSlugAndIdNot(s.getId(), slug, id)) {
            throw new BusinessException(HttpStatus.CONFLICT, "Já existe um projeto " + slug + " neste squad.");
        }
        String contexto = in.contextoMd() == null || in.contextoMd().isBlank() ? null : regra(() -> TarefaRegras.link(in.contextoMd()));
        Projeto p = id == null ? new Projeto(s.getId()) : projeto(id);
        p.editar(s.getId(), slug, texto(in.nome(), 120, "nome"), opcional(in.descricao(), 4000), contexto,
                Boolean.TRUE.equals(in.arquivado()));
        return projetos.save(p);
    }

    @Transactional
    public void removerProjeto(long id) {
        Projeto p = projeto(id);
        if (com.geomis.docs.AreaAgente.reservado(p.getPasta())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "O projeto da pasta Sistema é mantido pelo agente e não pode ser apagado.");
        }
        if (tarefas.existsByProjetoId(id)) throw new BusinessException(HttpStatus.CONFLICT, "O projeto tem tarefas. Arquive ou mova antes.");
        projetos.delete(p);
    }

    // ---------- tarefas ----------

    public List<Tarefa> listarTarefas(Filtro f) {
        String busca = f.busca() == null || f.busca().isBlank() ? null : TarefaRegras.fold(f.busca());
        String tag = f.tag() == null || f.tag().isBlank() ? null : f.tag().trim().toLowerCase(Locale.ROOT);
        Set<String> status = f.status() == null || f.status().isEmpty() ? null
                : new HashSet<>(f.status().stream().map(s -> regra(() -> TarefaRegras.status(s))).toList());
        return tarefas.findAllByOrderBySquadIdAscStatusAscOrdemAsc().stream()
                .filter(t -> f.squadId() == null || t.getSquadId().equals(f.squadId()))
                .filter(t -> f.projetoId() == null || (f.projetoId() == 0 ? t.getProjetoId() == null : f.projetoId().equals(t.getProjetoId())))
                .filter(t -> status == null || status.contains(t.getStatus()))
                .filter(t -> f.prioridade() == null || f.prioridade().equalsIgnoreCase(t.getPrioridade()))
                .filter(t -> tag == null || t.getTags().contains(tag))
                .filter(t -> busca == null || TarefaRegras.fold(t.getTitulo() + " " + Objects.toString(t.getDescricao(), "")).contains(busca))
                .filter(t -> f.concluidasDesde() == null || (t.getConcluidaEm() != null && !t.getConcluidaEm().isBefore(f.concluidasDesde())))
                .toList();
    }

    public Tarefa get(long id) {
        return tarefas.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Tarefa #" + id + " não existe."));
    }

    @Transactional
    public Tarefa criar(TarefaInput in) {
        if (in.squadId() == null) throw new BusinessException("Informe o squadId.");
        Squad s = squad(in.squadId());
        if (s.isArquivado()) throw new BusinessException("Squad arquivado não aceita tarefas novas.");
        Tarefa t = new Tarefa(s.getId());
        aplicar(t, in, true);
        String status = regra(() -> TarefaRegras.status(in.status()));
        String motivo = in.motivoBloqueio();
        regra(() -> TarefaRegras.motivo(status, motivo));
        t.mudarStatus(status, motivo);
        t.setOrdem(tarefas.maxOrdem(s.getId(), status) + 1);
        return tarefas.save(t);
    }

    @Transactional
    public Tarefa atualizar(long id, TarefaInput in) {
        Tarefa t = get(id);
        String antigoStatus = t.getStatus();
        Long antigoSquad = t.getSquadId();
        aplicar(t, in, false);
        String status = in.status() == null ? antigoStatus : regra(() -> TarefaRegras.status(in.status()));
        String motivo = in.motivoBloqueio() != null ? in.motivoBloqueio() : t.getMotivoBloqueio();
        regra(() -> TarefaRegras.motivo(status, motivo));
        t.mudarStatus(status, motivo);
        if (!status.equals(antigoStatus) || !t.getSquadId().equals(antigoSquad)) {
            t.setOrdem(tarefas.maxOrdem(t.getSquadId(), status) + 1); // mudou de coluna: vai para o fim
        }
        return t;
    }

    /** Move para a coluna {@code status}, antes de {@code antesDeId} (ou para o fim), e renumera a coluna. */
    @Transactional
    public Tarefa mover(long id, String status, Long antesDeId, String motivo) {
        Tarefa t = get(id);
        String novo = regra(() -> TarefaRegras.status(status));
        String m = motivo != null ? motivo : ("BLOQUEADO".equals(novo) ? t.getMotivoBloqueio() : null);
        regra(() -> TarefaRegras.motivo(novo, m));
        t.mudarStatus(novo, m);
        List<Tarefa> coluna = new ArrayList<>(tarefas.findBySquadIdAndStatusOrderByOrdemAsc(t.getSquadId(), novo));
        coluna.removeIf(x -> x.getId().equals(t.getId()));
        int pos = coluna.size();
        if (antesDeId != null) {
            for (int i = 0; i < coluna.size(); i++) if (coluna.get(i).getId().equals(antesDeId)) { pos = i; break; }
        }
        coluna.add(pos, t);
        for (int i = 0; i < coluna.size(); i++) coluna.get(i).setOrdem(i + 1);
        return t;
    }

    @Transactional
    public void remover(long id) {
        tarefas.delete(get(id));
    }

    public Map<Long, Map<String, Long>> contagemPorSquad() {
        Map<Long, Map<String, Long>> out = new HashMap<>();
        for (Tarefa t : tarefas.findAll()) {
            out.computeIfAbsent(t.getSquadId(), k -> new TreeMap<>()).merge(t.getStatus(), 1L, Long::sum);
        }
        return out;
    }

    public Map<Long, Map<String, Long>> contagemPorProjeto() {
        Map<Long, Map<String, Long>> out = new HashMap<>();
        for (Tarefa t : tarefas.findAll()) {
            if (t.getProjetoId() != null) out.computeIfAbsent(t.getProjetoId(), k -> new TreeMap<>()).merge(t.getStatus(), 1L, Long::sum);
        }
        return out;
    }

    public Optional<Squad> squadOpt(Long id) { return id == null ? Optional.empty() : squads.findById(id); }
    public Optional<Projeto> projetoOpt(Long id) { return id == null ? Optional.empty() : projetos.findById(id); }

    // ---------- interno ----------

    private void aplicar(Tarefa t, TarefaInput in, boolean nova) {
        Long squadId = in.squadId() == null ? t.getSquadId() : in.squadId();
        Squad s = squad(squadId);
        Long projetoId = in.projetoId() == null || in.projetoId() == 0 ? null : in.projetoId();
        if (projetoId != null) {
            Projeto p = projeto(projetoId);
            if (!p.getSquadId().equals(s.getId())) throw new BusinessException("O projeto não é deste squad.");
            if (nova && p.isArquivado()) throw new BusinessException("Projeto arquivado não aceita tarefas novas.");
        }
        t.editar(s.getId(), projetoId, texto(in.titulo(), 200, "título"), opcional(in.descricao(), 8000),
                regra(() -> TarefaRegras.prioridade(in.prioridade())), regra(() -> TarefaRegras.tags(in.tags())),
                regra(() -> TarefaRegras.link(in.link())));
    }

    private Squad squad(long id) {
        return squads.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Squad #" + id + " não existe."));
    }

    private Projeto projeto(long id) {
        return projetos.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Projeto #" + id + " não existe."));
    }

    private static <T> T regra(Supplier<T> s) {
        try {
            return s.get();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }

    private static String texto(String s, int max, String campo) {
        String v = s == null ? "" : s.trim();
        if (v.isEmpty() || v.length() > max) throw new BusinessException("Informe " + campo + " com até " + max + " caracteres.");
        return v;
    }

    private static String opcional(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }
}
