package com.geomis.command;

import com.geomis.lembretes.LembreteTemplate;
import com.geomis.lembretes.QuandoParser;
import com.geomis.lembretes.Recorrencia;
import com.geomis.tarefas.TarefaTemplate;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TemplatesTest {
    static final LocalDate HOJE = LocalDate.of(2026, 12, 11); // sexta

    @Test
    void quandoUnica() {
        assertEquals(LocalDateTime.of(2026, 12, 18, 15, 0), QuandoParser.parse("18/12/2026 15:00", HOJE).dataHora());
        assertEquals(LocalDateTime.of(2026, 12, 18, 15, 0), QuandoParser.parse("18/12 às 15h", HOJE).dataHora());
        assertEquals(LocalDateTime.of(2027, 1, 5, 9, 30), QuandoParser.parse("05/01 9h30", HOJE).dataHora(), "sem ano e já passou: ano que vem");
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), QuandoParser.parse("Amanhã às 9h", HOJE).dataHora());
        assertEquals(LocalDateTime.of(2026, 12, 11, 17, 45), QuandoParser.parse("hoje 17:45", HOJE).dataHora());
        assertEquals("UNICA", QuandoParser.parse("18/12/26 8h", HOJE).tipo());
    }

    @Test
    void quandoRecorrente() {
        Recorrencia d = QuandoParser.parse("todo dia 9h30", HOJE);
        assertEquals("DIARIA", d.tipo());
        assertEquals(LocalTime.of(9, 30), d.hora());
        Recorrencia s = QuandoParser.parse("toda quinta-feira às 09:00", HOJE);
        assertEquals("SEMANAL", s.tipo());
        assertEquals(DayOfWeek.THURSDAY, s.diaSemana());
        assertEquals(DayOfWeek.SATURDAY, QuandoParser.parse("todo sábado 10h", HOJE).diaSemana());
        Recorrencia m = QuandoParser.parse("todo mês dia 5 8h", HOJE);
        assertEquals("MENSAL", m.tipo());
        assertEquals(Integer.valueOf(5), m.diaMes());
        assertEquals(LocalTime.of(8, 0), m.hora());
        assertEquals(Integer.valueOf(31), QuandoParser.parse("todo dia 31 do mês às 18h", HOJE).diaMes());
    }

    @Test
    void quandoInvalido() {
        for (String bad : List.of("", "semana que vem", "todo dia", "toda quinta", "32/12 10h", "amanhã")) {
            assertThrows(IllegalArgumentException.class, () -> QuandoParser.parse(bad, HOJE), bad);
        }
    }

    @Test
    void modeloDeTarefa() {
        String txt = """
                --Tarefa pelo Agente--
                Título: Validar template na Omne
                Squad: guardian
                Projeto (opcional): guardian_whatsapp
                Coluna: bloqueado
                Prioridade: ALTA
                Tags (opcional, separe por espaço): #daily omne
                Motivo do bloqueio (só se a coluna for bloqueado): aguardando acesso
                Descrição (opcional): primeira linha
                segunda linha""";
        assertTrue(TarefaTemplate.matches(txt));
        var r = TarefaTemplate.parse(txt);
        assertTrue(r.ok(), String.valueOf(r.errors()));
        var d = r.draft();
        assertEquals("Validar template na Omne", d.titulo());
        assertEquals("guardian_whatsapp", d.projeto());
        assertEquals("BLOQUEADO", d.status());
        assertEquals("ALTA", d.prioridade());
        assertEquals(List.of("daily", "omne"), d.tags());
        assertEquals("primeira linha\nsegunda linha", d.descricao());

        var vazio = TarefaTemplate.parse(TarefaTemplate.blank("", ""));
        assertFalse(vazio.ok());
        assertTrue(vazio.errors().get(0).contains("Título"));
        var bloqueadoSemMotivo = TarefaTemplate.parse("--tarefa pelo agente--\nTítulo: x\nColuna: bloqueado");
        assertTrue(bloqueadoSemMotivo.errors().stream().anyMatch(e -> e.contains("Motivo")));
        assertFalse(TarefaTemplate.matches("crie uma tarefa para mim"));
    }

    @Test
    void modeloDeLembrete() {
        String txt = """
                --Lembrete pelo Agente--
                Título: Alinhamento Projeto X
                Quando: 18/12 às 15h
                Avisar quantos minutos antes: 10 min
                Participantes (opcional): Mario (empresa X), Carla (gerente)
                Documento (opcional): guardian/projects/x/README.md
                Mensagem (opcional, pode ter várias linhas): Validar o webhook.
                Confirmar a data da virada.""";
        var r = LembreteTemplate.parse(txt, HOJE);
        assertTrue(r.ok(), String.valueOf(r.errors()));
        var in = r.input();
        assertEquals("Alinhamento Projeto X", in.titulo());
        assertEquals(LocalDateTime.of(2026, 12, 18, 15, 0), in.recorrencia().dataHora());
        assertEquals(Integer.valueOf(10), in.antecedenciaMin());
        assertEquals(2, in.participantes().size());
        assertEquals("empresa X", in.participantes().get(0).detalhe());
        assertEquals("Validar o webhook.\nConfirmar a data da virada.", in.mensagem());
        assertEquals("guardian/projects/x/README.md", in.contextoMd());

        var semQuando = LembreteTemplate.parse(LembreteTemplate.blank("Daily"), HOJE);
        assertFalse(semQuando.ok());
        assertTrue(semQuando.errors().get(0).contains("Quando"));
    }
}
