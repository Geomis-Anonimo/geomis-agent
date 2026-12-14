package com.geomis.tarefas;

import com.geomis.docs.DocsMoved;
import com.geomis.lembretes.Lembrete;
import com.geomis.lembretes.LembreteRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Renomear ou mover uma pasta/arquivo em Documentos NÃO cria nada novo no board (REGRAS.md 14.2, "Renomear e mover").
 * Os mesmos registros (mesmos ids) passam a apontar para o caminho novo:
 * empresa/time/projeto (pasta, e nome + slug quando eram o nome da pasta), contexto do projeto,
 * {@code link} das tarefas e {@code contextoMd} dos lembretes. Roda na transação do move (evento síncrono):
 * se algo falhar, o caminho também não muda.
 */
@Service
public class BoardRelink {
    private static final Logger log = LoggerFactory.getLogger(BoardRelink.class);

    public record Resultado(int empresas, int times, int projetos, int tarefas, int lembretes) {}

    private final EmpresaRepository empresas;
    private final SquadRepository squads;
    private final ProjetoRepository projetos;
    private final TarefaRepository tarefas;
    private final LembreteRepository lembretes;

    public BoardRelink(EmpresaRepository empresas, SquadRepository squads, ProjetoRepository projetos,
                       TarefaRepository tarefas, LembreteRepository lembretes) {
        this.empresas = empresas;
        this.squads = squads;
        this.projetos = projetos;
        this.tarefas = tarefas;
        this.lembretes = lembretes;
    }

    @EventListener
    public void onMoved(DocsMoved e) {
        Resultado r = religar(e.from(), e.to());
        if (r.empresas() + r.times() + r.projetos() + r.tarefas() + r.lembretes() > 0) {
            log.info("Vínculos acompanharam {} → {}: {} empresas, {} times, {} projetos, {} tarefas, {} lembretes",
                    e.from(), e.to(), r.empresas(), r.times(), r.projetos(), r.tarefas(), r.lembretes());
        }
    }

    public Resultado religar(String from, String to) {
        int ne = 0, ns = 0, np = 0, nt = 0, nl = 0;

        // 1. Quem estava "arquivado" no destino (pasta apagada antes) sai do caminho: não pode haver dois no mesmo.
        for (Squad s : squads.findByPastaIsNotNull()) {
            if (sob(s.getPasta(), to) != null && sob(s.getPasta(), from) == null) { s.soltarPasta(); squads.save(s); }
        }
        for (Projeto p : projetos.findByPastaIsNotNull()) {
            if (sob(p.getPasta(), to) != null && sob(p.getPasta(), from) == null) { p.soltarPasta(); projetos.save(p); }
        }
        for (Empresa e : empresas.findAll()) {
            if (sob(e.getPasta(), to) != null && sob(e.getPasta(), from) == null) {
                e.religar("(arquivada " + e.getId() + ")", null, null); // pasta é única e obrigatória na empresa
                empresas.saveAndFlush(e);
            }
        }

        // 2. Empresa (pasta da raiz). Se a pasta saiu da raiz, deixa como está: a sincronização arquiva.
        if (!to.contains("/")) {
            for (Empresa e : empresas.findAll()) {
                String nova = sob(e.getPasta(), from) == null ? null : trocar(e.getPasta(), from, to);
                if (nova == null) continue;
                String nome = acompanha(e.getNome(), e.getPasta(), nova);
                String slug = nome == null ? null
                        : BoardSync.unico(DocBoardMap.slug(nome), null, x -> empresas.existsBySlugAndIdNot(x, e.getId()));
                e.religar(nova, slug, nome);
                empresas.saveAndFlush(e);
                ne++;
            }
        }

        // 3. Times
        for (Squad s : squads.findByPastaIsNotNull()) {
            String nova = trocar(s.getPasta(), from, to);
            if (nova == null) continue;
            String nome = acompanha(s.getNome(), s.getPasta(), nova);
            String slug = nome == null ? null : BoardSync.unico(DocBoardMap.slug(nome), null, x -> squads.existsBySlugAndIdNot(x, s.getId()));
            s.religar(nova, slug, nome, null);
            squads.saveAndFlush(s);
            ns++;
        }

        // 4. Projetos (pasta e documento de contexto)
        for (Projeto p : projetos.findAll()) {
            boolean mudou = false;
            String nova = p.getPasta() == null ? null : trocar(p.getPasta(), from, to);
            if (nova != null) {
                String nome = acompanha(p.getNome(), p.getPasta(), nova);
                String slug = nome == null ? null : BoardSync.unico(DocBoardMap.slug(nome), null,
                        x -> projetos.existsBySquadIdAndSlugAndIdNot(p.getSquadId(), x, p.getId()));
                p.religar(nova, slug, nome, null);
                mudou = true;
                np++;
            }
            String ctx = trocar(p.getContextoMd(), from, to);
            if (ctx != null) { p.setContextoMd(ctx); mudou = true; }
            if (mudou) projetos.saveAndFlush(p);
        }

        // 5. Tarefas (link .md) e lembretes (contextoMd)
        for (Tarefa t : tarefas.findAll()) {
            String novo = trocar(t.getLink(), from, to);
            if (novo != null) { t.religar(novo); tarefas.save(t); nt++; }
        }
        for (Lembrete l : lembretes.findAll()) {
            String novo = trocar(l.getContextoMd(), from, to);
            if (novo != null) { l.religarContexto(novo); lembretes.save(l); nl++; }
        }
        return new Resultado(ne, ns, np, nt, nl);
    }

    /** Resto do caminho se {@code valor} é {@code base} ou está dentro dela; senão null. */
    private static String sob(String valor, String base) {
        if (valor == null) return null;
        if (valor.equals(base)) return "";
        return valor.startsWith(base + "/") ? valor.substring(base.length()) : null;
    }

    /** Caminho novo se {@code valor} é o caminho movido ou está dentro dele; senão null. */
    static String trocar(String valor, String from, String to) {
        if (valor == null) return null;
        String v = valor.strip();
        String resto = sob(v, from);
        return resto == null ? null : to + resto;
    }

    /** Se o nome era o nome da pasta antiga e o nome da pasta mudou, devolve o nome novo; senão null (nome fica). */
    private static String acompanha(String nome, String pastaAntiga, String pastaNova) {
        String antigo = DocBoardMap.nome(pastaAntiga);
        String novo = DocBoardMap.nome(pastaNova);
        if (antigo.equals(novo) || !antigo.equals(nome)) return null;
        return novo.length() > 120 ? novo.substring(0, 120) : novo;
    }
}
