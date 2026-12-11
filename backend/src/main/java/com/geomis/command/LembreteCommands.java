package com.geomis.command;

import com.geomis.common.BusinessException;
import com.geomis.lembretes.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Lembretes pelo WhatsApp, sem IA. */
@Configuration
public class LembreteCommands {
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    @Bean
    Command criarLembrete() {
        return new Command() {
            public String name() { return "/criar-lembrete"; }
            public String usage() { return "/criar-lembrete [título]"; }
            public String description() { return "Envia o modelo para criar um lembrete"; }
            public String run(Context ctx) {
                return "Copie, preencha e me envie:\n\n" + LembreteTemplate.blank(ctx.args())
                        + "\n\n_Quando: " + QuandoParser.EXEMPLOS + "_"
                        + "\n_Participantes: Mario (empresa X), Carla (gerente)_";
            }
        };
    }

    @Bean
    TemplateHandler lembreteTemplateHandler(LembreteService service) {
        return new TemplateHandler() {
            public boolean matches(String text) { return LembreteTemplate.matches(text); }
            public String handle(String text) {
                LembreteTemplate.Result r = LembreteTemplate.parse(text, LocalDate.now(Recorrencia.FUSO));
                if (!r.ok()) {
                    return TarefaCommands.erro(r.errors(), LembreteTemplate.blank(""));
                }
                try {
                    Lembrete l = service.criar(r.input());
                    return "✅ Lembrete #" + l.getId() + " criado\n" + linha(l)
                            + "\nAviso " + l.getAntecedenciaMin() + " min antes, pelos canais de Notificações.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    @Bean
    Command listarLembretes(LembreteService service) {
        return new Command() {
            public String name() { return "/listar-lembretes"; }
            public String description() { return "Lista os lembretes ativos"; }
            public String run(Context ctx) {
                List<Lembrete> ativos = service.listar(Boolean.TRUE);
                if (ativos.isEmpty()) return "⏰ Nenhum lembrete ativo.\nPara criar: /criar-lembrete";
                StringBuilder sb = new StringBuilder("⏰ Lembretes ativos (" + ativos.size() + ")\n");
                ativos.stream().limit(40).forEach(l -> sb.append('\n').append(linha(l)));
                sb.append("\n\nPara remover: /remover-lembrete <número>");
                return sb.toString();
            }
        };
    }

    @Bean
    Command removerLembrete(LembreteService service) {
        return new Command() {
            public String name() { return "/remover-lembrete"; }
            public String usage() { return "/remover-lembrete <número>"; }
            public String description() { return "Apaga um lembrete pelo número"; }
            public String run(Context ctx) {
                String arg = ctx.args().replace("#", "").trim();
                if (!arg.matches("\\d{1,12}")) return "⚠️ Uso: /remover-lembrete <número>\nVeja os números com /listar-lembretes";
                try {
                    Lembrete l = service.get(Long.parseLong(arg));
                    service.remover(l.getId());
                    return "🗑️ Lembrete #" + l.getId() + " (" + l.getTitulo() + ") removido.";
                } catch (BusinessException e) {
                    return "⚠️ " + e.getMessage();
                }
            }
        };
    }

    static String linha(Lembrete l) {
        String prox = l.getProximaOcorrencia() == null ? "—"
                : l.getProximaOcorrencia().atZoneSameInstant(Recorrencia.FUSO).format(DT);
        return "#" + l.getId() + " " + l.getTitulo() + "\n   " + l.recorrencia().descrever() + " · próximo: " + prox;
    }
}
