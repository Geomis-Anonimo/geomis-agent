package com.geomis.command;

import com.geomis.common.BusinessException;
import com.geomis.common.Text;
import com.geomis.tarefas.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.*;

/** Board de tarefas pelo WhatsApp, sem IA. */
@Configuration
public class TarefaCommands {

    static final Map<String, String> COLUNA = Map.of("A_FAZER", "📝 A fazer", "FAZENDO", "🔨 Fazendo",
            "BLOQUEADO", "⛔ Bloqueado", "FEITO", "✅ Feito");

    @Bean
    Command criarTarefa(TarefaService service) {
        return new Command() {
            public String name() { return "/criar-tarefa"; }
            public String usage() { return "/criar-tarefa [título]"; }
            public String description() { return "Envia o modelo para criar uma tarefa"; }
            public String run(Context ctx) {
                List<Squad> squads = service.listarSquads(false);
                if (squads.isEmpty()) return "⚠️ Nenhum squad cadastrado. Crie um no painel (Tarefas › Squads e projetos).";
                String sugerido = squads.size() == 1 ? squads.get(0).getSlug() : "";
                return "Copie, preencha e me envie:\n\n" + TarefaTemplate.blank(ctx.args(), sugerido)
                        + "\n\n_Squads: " + String.join(", ", squads.stream().map(Squad::getSlug).toList()) + "_";
            }
        };
    }

    @Bean
    TemplateHandler tarefaTemplateHandler(TarefaService service) {
        return new TemplateHandler() {
            public boolean matches(String text) { return TarefaTemplate.matches(text); }
            public String handle(String text) {
                TarefaTemplate.Result r = TarefaTemplate.parse(text);
                if (!r.ok()) return erro(r.errors(), TarefaTemplate.blank("", ""));
                TarefaTemplate.Draft d = r.draft();
                try {
                    Squad squad = resolveSquad(service, d.squad());
                    Long projetoId = null;
                    if (d.projeto() != null) projetoId = resolveProjeto(service, squad, d.projeto()).getId();
                    Tarefa t = service.criar(new TarefaService.TarefaInput(squad.getId(), projetoId, d.titulo(), d.descricao(),
                            d.status(), d.prioridade(), d.tags(), null, d.motivoBloqueio()));
                    return "✅ Tarefa #" + t.getId() + " criada\n" + linha(t, service) + "\nSquad: " + squad.getNome();
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    @Bean
    Command listarTarefas(TarefaService service) {
        return new Command() {
            public String name() { return "/listar-tarefas"; }
            public String usage() { return "/listar-tarefas [squad]"; }
            public String description() { return "Lista as tarefas abertas (a fazer, fazendo, bloqueado)"; }
            public String run(Context ctx) {
                Long squadId = null;
                String titulo = "📋 Tarefas abertas";
                if (!ctx.args().isBlank()) {
                    try {
                        Squad s = resolveSquad(service, ctx.args());
                        squadId = s.getId();
                        titulo += " · " + s.getNome();
                    } catch (BusinessException e) {
                        return "⚠️ " + e.getMessage();
                    }
                }
                List<Tarefa> abertas = service.listarTarefas(new TarefaService.Filtro(squadId, null,
                        List.of("A_FAZER", "FAZENDO", "BLOQUEADO"), null, null, null, null));
                if (abertas.isEmpty()) return titulo + "\n\nNada aberto. 🎉\nPara criar: /criar-tarefa";
                StringBuilder sb = new StringBuilder(titulo + " (" + abertas.size() + ")\n");
                for (String col : List.of("FAZENDO", "BLOQUEADO", "A_FAZER")) {
                    List<Tarefa> l = abertas.stream().filter(t -> t.getStatus().equals(col)).toList();
                    if (l.isEmpty()) continue;
                    sb.append('\n').append(COLUNA.get(col)).append('\n');
                    l.stream().limit(25).forEach(t -> sb.append(linha(t, service)).append('\n'));
                    if (l.size() > 25) sb.append("   … e mais ").append(l.size() - 25).append('\n');
                }
                sb.append("\nMover: /mover-tarefa <número> <coluna>\nRemover: /remover-tarefa <número>");
                return sb.toString();
            }
        };
    }

    @Bean
    Command moverTarefa(TarefaService service) {
        return new Command() {
            public String name() { return "/mover-tarefa"; }
            public String usage() { return "/mover-tarefa <número> <coluna> [motivo]"; }
            public String description() { return "Muda a coluna: a fazer, fazendo, bloqueado (com motivo) ou feito"; }
            public String run(Context ctx) {
                String[] p = ctx.args().replace("#", "").trim().split("\\s+", 2);
                String uso = "⚠️ Uso: /mover-tarefa <número> <coluna> [motivo]\nEx.: /mover-tarefa 3 fazendo\n     /mover-tarefa 3 bloqueado aguardando acesso";
                if (p.length < 2 || !p[0].matches("\\d{1,12}")) return uso;
                String resto = p[1].trim();
                String status = null;
                String motivo = null;
                // "a fazer" tem duas palavras: tenta primeiro as duas
                String[] w = resto.split("\\s+", 3);
                if (w.length >= 2 && TarefaTemplate.coluna(w[0] + " " + w[1]) != null && Text.key(w[0] + w[1]).equals("afazer")) {
                    status = "A_FAZER";
                    motivo = w.length == 3 ? w[2] : null;
                } else {
                    String[] w2 = resto.split("\\s+", 2);
                    status = TarefaTemplate.coluna(w2[0]);
                    motivo = w2.length == 2 ? w2[1] : null;
                }
                if (status == null) return uso;
                if (!"BLOQUEADO".equals(status)) motivo = null;
                try {
                    Tarefa t = service.mover(Long.parseLong(p[0]), status, null, motivo);
                    return "↪️ Tarefa #" + t.getId() + " agora em " + COLUNA.get(t.getStatus()) + "\n" + linha(t, service);
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    @Bean
    Command removerTarefa(TarefaService service) {
        return new Command() {
            public String name() { return "/remover-tarefa"; }
            public String usage() { return "/remover-tarefa <número>"; }
            public String description() { return "Apaga uma tarefa pelo número"; }
            public String run(Context ctx) {
                String arg = ctx.args().replace("#", "").trim();
                if (!arg.matches("\\d{1,12}")) return "⚠️ Uso: /remover-tarefa <número>\nVeja os números com /listar-tarefas";
                try {
                    Tarefa t = service.get(Long.parseLong(arg));
                    service.remover(t.getId());
                    return "🗑️ Tarefa #" + t.getId() + " (" + t.getTitulo() + ") removida.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    // ---------- helpers ----------

    static String linha(Tarefa t, TarefaService service) {
        StringBuilder sb = new StringBuilder("#").append(t.getId()).append(' ').append(t.getTitulo());
        if (!"MEDIA".equals(t.getPrioridade())) sb.append(" [").append(t.getPrioridade().toLowerCase()).append(']');
        service.projetoOpt(t.getProjetoId()).ifPresent(p -> sb.append(" · ").append(p.getNome()));
        if (t.getMotivoBloqueio() != null) sb.append("\n   motivo: ").append(t.getMotivoBloqueio());
        return sb.toString();
    }

    /** Squad pelo slug ou nome (sem acento). Vazio e só um squad = ele. */
    static Squad resolveSquad(TarefaService service, String raw) {
        List<Squad> squads = service.listarSquads(false);
        if (squads.isEmpty()) throw new BusinessException("Nenhum squad cadastrado. Crie um no painel.");
        if (raw == null || raw.isBlank()) {
            if (squads.size() == 1) return squads.get(0);
            throw new BusinessException("Informe o squad: " + String.join(", ", squads.stream().map(Squad::getSlug).toList()));
        }
        String k = Text.key(raw);
        return squads.stream().filter(s -> Text.key(s.getSlug()).equals(k) || Text.key(s.getNome()).equals(k)).findFirst()
                .orElseThrow(() -> new BusinessException("Squad \"" + raw.trim() + "\" não encontrado. Squads: "
                        + String.join(", ", squads.stream().map(Squad::getSlug).toList())));
    }

    static Projeto resolveProjeto(TarefaService service, Squad squad, String raw) {
        List<Projeto> projetos = service.listarProjetos(squad.getId(), false);
        String k = Text.key(raw);
        return projetos.stream().filter(p -> Text.key(p.getSlug()).equals(k) || Text.key(p.getNome()).equals(k)).findFirst()
                .orElseThrow(() -> new BusinessException("Projeto \"" + raw.trim() + "\" não encontrado em " + squad.getNome()
                        + (projetos.isEmpty() ? " (sem projetos)." : ". Projetos: "
                           + String.join(", ", projetos.stream().map(Projeto::getSlug).toList()))));
    }

    static String erro(List<String> erros, String modelo) {
        return "⚠️ Não consegui salvar:\n• " + String.join("\n• ", erros) + "\n\nModelo:\n" + modelo;
    }
}
