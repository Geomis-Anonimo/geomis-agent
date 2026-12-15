package com.geomis.tarefas;

import com.geomis.docs.DocNodeRepository;
import com.geomis.usuarios.Atual;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocService;
import com.geomis.docs.DocsChanged;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Predicate;

/**
 * Mantém empresas, times e projetos do board iguais à árvore de Documentos (regra em DocBoardMap).
 * Só mexe no que veio de uma pasta: o que foi criado na mão fica como está.
 * Pasta nova → cria; pasta que sumiu → arquiva (tarefas ficam); pasta que voltou → desarquiva.
 */
@Service
public class BoardSync {
    private static final Logger log = LoggerFactory.getLogger(BoardSync.class);

    public record Resultado(int empresas, int times, int projetos, int criados, int arquivados) {}

    private final EmpresaRepository empresas;
    private final SquadRepository squads;
    private final ProjetoRepository projetos;
    private final DocService docs;
    private final TransactionTemplate tx;
    private final Executor executor;
    /** Usuários com sincronização já na fila (várias mudanças seguidas viram uma só, por usuário). */
    private final Set<String> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final DocNodeRepository docNodes;

    public BoardSync(EmpresaRepository empresas, SquadRepository squads, ProjetoRepository projetos, DocService docs,
                     TransactionTemplate tx, @Qualifier("webhookExecutor") Executor executor, DocNodeRepository docNodes) {
        this.docNodes = docNodes;
        this.empresas = empresas;
        this.squads = squads;
        this.projetos = projetos;
        this.docs = docs;
        this.tx = tx;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDocsChanged(DocsChanged e) {
        if (e.owner() != null) Atual.como(e.owner(), this::agendar);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        for (String owner : Atual.sistema(docNodes::owners)) Atual.como(owner, this::agendar);
    }

    /** Várias mudanças seguidas (importação de pasta) viram uma sincronização só. Roda como o usuário atual. */
    void agendar() {
        String owner = Atual.email();
        if (!pending.add(owner)) return;
        try {
            executor.execute(() -> { // o executor leva o usuário atual junto (Atual::propagar)
                pending.remove(owner);
                try {
                    sincronizar();
                } catch (Exception ex) {
                    log.warn("Sincronização do board com Documentos falhou: {}", ex.getMessage());
                }
            });
        } catch (RejectedExecutionException ex) {
            pending.remove(owner);
            log.warn("Fila ocupada: sincronização do board fica para a próxima mudança");
        }
    }

    public synchronized Resultado sincronizar() {
        List<String> folders = new ArrayList<>();
        List<String> files = new ArrayList<>();
        for (DocEntry e : docs.tree()) (e.folder() ? folders : files).add(e.path());
        DocBoardMap.Mapa mapa = DocBoardMap.ler(folders, files);
        Resultado r = tx.execute(s -> aplicar(mapa));
        if (r != null && (r.criados() > 0 || r.arquivados() > 0)) {
            log.info("Board sincronizado com Documentos: {} criados, {} arquivados", r.criados(), r.arquivados());
        }
        return r;
    }

    private Resultado aplicar(DocBoardMap.Mapa mapa) {
        int criados = 0;
        int arquivados = 0;

        // empresas
        Map<String, Empresa> empresaPorPasta = new HashMap<>();
        for (Empresa e : empresas.findAll()) empresaPorPasta.put(e.getPasta(), e);
        Set<String> vistas = new HashSet<>();
        for (DocBoardMap.EmpresaPasta ep : mapa.empresas()) {
            vistas.add(ep.pasta());
            Empresa e = empresaPorPasta.get(ep.pasta());
            if (e == null) {
                e = new Empresa(unico(DocBoardMap.slug(ep.nome()), null, empresas::existsBySlug), cortar(ep.nome()), ep.pasta());
                criados++;
            }
            e.presente();
            empresaPorPasta.put(ep.pasta(), empresas.save(e));
        }
        for (Empresa e : empresaPorPasta.values()) {
            if (!vistas.contains(e.getPasta()) && !e.isArquivado()) { e.ausente(); arquivados++; }
        }

        // times
        Map<String, Squad> timePorPasta = new HashMap<>();
        for (Squad s : squads.findByPastaIsNotNull()) timePorPasta.put(s.getPasta(), s);
        List<Squad> soltos = squads.findAll().stream().filter(s -> s.getPasta() == null && s.isPastaAusente()).toList();
        vistas.clear();
        for (DocBoardMap.TimePasta tp : mapa.times()) {
            vistas.add(tp.pasta());
            Squad s = timePorPasta.get(tp.pasta());
            Empresa emp = empresaPorPasta.get(tp.empresaPasta());
            if (s == null) { // time arquivado que perdeu a pasta e voltou com o mesmo nome: volta o mesmo, sem duplicata
                s = soltos.stream().filter(x -> x.reaproveitavel(emp.getId(), tp.nome())).findFirst().orElse(null);
                if (s != null) s.religar(tp.pasta(), null, null, emp.getId());
            }
            if (s == null) {
                Empresa e = emp;
                String slug = unico(DocBoardMap.slug(tp.nome()), DocBoardMap.slug(tp.nome() + "-" + e.getNome()), squads::existsBySlug);
                s = Squad.daPasta(slug, cortar(tp.nome()), e.getId(), tp.pasta());
                criados++;
            }
            else s.religar(s.getPasta(), null, null, empresaPorPasta.get(tp.empresaPasta()).getId()); // time movido de empresa
            s.presente();
            timePorPasta.put(tp.pasta(), squads.save(s));
        }
        for (Squad s : timePorPasta.values()) {
            if (!vistas.contains(s.getPasta()) && !s.isArquivado()) { s.ausente(); arquivados++; }
        }

        // projetos
        Map<String, Projeto> projetoPorPasta = new HashMap<>();
        for (Projeto p : projetos.findByPastaIsNotNull()) projetoPorPasta.put(p.getPasta(), p);
        List<Projeto> projetosSoltos = projetos.findAll().stream().filter(p -> p.getPasta() == null && p.isPastaAusente()).toList();
        vistas.clear();
        for (DocBoardMap.ProjetoPasta pp : mapa.projetos()) {
            vistas.add(pp.pasta());
            Projeto p = projetoPorPasta.get(pp.pasta());
            Long squadId = timePorPasta.get(pp.timePasta()).getId();
            if (p == null) {
                p = projetosSoltos.stream().filter(x -> x.reaproveitavel(squadId, pp.nome())).findFirst().orElse(null);
                if (p != null) p.religar(pp.pasta(), null, null, squadId);
            }
            if (p == null) {
                String slug = unico(DocBoardMap.slug(pp.nome()), null, x -> projetos.existsBySquadIdAndSlug(squadId, x));
                p = Projeto.daPasta(squadId, slug, cortar(pp.nome()), pp.readme(), pp.pasta());
                criados++;
            }
            else p.religar(p.getPasta(), null, null, squadId); // projeto movido de time
            p.presente();
            p.documentoPadrao(pp.readme());
            projetoPorPasta.put(pp.pasta(), projetos.save(p));
        }
        for (Projeto p : projetoPorPasta.values()) {
            if (!vistas.contains(p.getPasta()) && !p.isArquivado()) { p.ausente(); arquivados++; }
        }

        return new Resultado(mapa.empresas().size(), mapa.times().size(), mapa.projetos().size(), criados, arquivados);
    }

    /** Slug livre: o base, senão a alternativa, senão base-2, base-3… */
    static String unico(String base, String alternativa, Predicate<String> existe) {
        if (!existe.test(base)) return base;
        if (alternativa != null && !existe.test(alternativa)) return alternativa;
        for (int i = 2; ; i++) {
            String sufixo = "-" + i;
            String s = (base.length() + sufixo.length() > 60 ? base.substring(0, 60 - sufixo.length()) : base) + sufixo;
            if (!existe.test(s)) return s;
        }
    }

    private static String cortar(String nome) {
        return nome.length() > 120 ? nome.substring(0, 120) : nome;
    }
}
