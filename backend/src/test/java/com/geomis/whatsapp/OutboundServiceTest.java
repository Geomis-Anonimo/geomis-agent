package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboundServiceTest {

    // sábado, 12/12/2026 10:00 em São Paulo
    static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, OutboundService.ZONE);

    WriteTargetRepository targets = mock(WriteTargetRepository.class);
    ScheduledMessageRepository scheduled = mock(ScheduledMessageRepository.class);
    AgentMessenger messenger = mock(AgentMessenger.class);
    GroupDirectory groups = mock(GroupDirectory.class);
    OutboundService service;

    final WriteTarget gac = new WriteTarget("120363000000000009@g.us", "GAC Guardian", true);
    final WriteTarget gacDev = new WriteTarget("120363000000000010@g.us", "GAC Dev", true);
    final WriteTarget ana = new WriteTarget("5511999998888@s.whatsapp.net", "Ana", false);

    @BeforeEach
    void setUp() {
        service = new OutboundService(targets, scheduled, messenger, groups, Clock.fixed(NOW.toInstant(), OutboundService.ZONE));
        when(targets.findAllByOrderByChatNameAsc()).thenReturn(List.of(ana, gacDev, gac));
        when(scheduled.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void entendeOsFormatosDeHorario() {
        assertEquals(NOW.withHour(15), service.parseWhen("15:00", NOW));
        assertEquals(NOW.withHour(15), service.parseWhen("15h", NOW));
        assertEquals(NOW.plusDays(1).withHour(9).withMinute(30), service.parseWhen("2026-12-13T09:30", NOW));
        assertEquals(NOW.plusDays(1).withHour(9).withMinute(30), service.parseWhen("2026-12-13 09:30", NOW));
        assertNull(service.parseWhen(" ", NOW));
    }

    @Test
    void recusaHorarioQueJaPassouOuLongeDemais() {
        assertThrows(BusinessException.class, () -> service.parseWhen("08:00", NOW));
        assertThrows(BusinessException.class, () -> service.parseWhen("2026-12-11T15:00", NOW));
        assertThrows(BusinessException.class, () -> service.parseWhen("2027-02-01T15:00", NOW));
        assertThrows(BusinessException.class, () -> service.parseWhen("amanhã cedo", NOW));
        assertThrows(BusinessException.class, () -> service.parseWhen("25:00", NOW));
    }

    @Test
    void achaAConversaPeloNomeOuNumeroSoEntreAsLiberadas() {
        assertSame(gac, service.resolve("gac guardian"));
        assertSame(gac, service.resolve("Guardian"));
        assertSame(ana, service.resolve("+55 11 99999-8888"));
        assertSame(ana, service.resolve("551199998888")); // sem o 9
        assertThrows(BusinessException.class, () -> service.resolve("GAC")); // ambíguo
        assertThrows(BusinessException.class, () -> service.resolve("Família"));
    }

    @Test
    void agendaParaDepoisSemEnviarAgora() {
        String r = service.sendOrSchedule("GAC Guardian", "finalizamos os testes", "15:00", "web:x");
        assertTrue(r.startsWith("Agendado"), r);
        verify(scheduled).save(argThat(m -> m.getSendAt().equals(NOW.withHour(15).toOffsetDateTime())
                && m.getChatJid().equals(gac.getChatJid()) && m.getText().equals("finalizamos os testes")));
        verifyNoInteractions(messenger);
    }

    @Test
    void semHorarioEnviaNaHora() {
        when(messenger.send(gac.getChatJid(), "oi")).thenReturn(true);
        assertTrue(service.sendOrSchedule("GAC Guardian", "oi", null, "web:x").startsWith("Mensagem enviada"));
        verify(scheduled, never()).save(any());
    }

    @Test
    void semConversaLiberadaNaoEnvia() {
        when(targets.findAllByOrderByChatNameAsc()).thenReturn(List.of());
        assertThrows(BusinessException.class, () -> service.sendOrSchedule("GAC Guardian", "oi", null, "web:x"));
        verifyNoInteractions(messenger);
    }

    @Test
    void agendadorEnviaOQueVenceuEMarcaFalhaSemPermissao() {
        ScheduledMessage ok = new ScheduledMessage(gac, "a", NOW.minusMinutes(1).toOffsetDateTime(), null);
        ScheduledMessage bloqueada = new ScheduledMessage(ana, "b", NOW.minusMinutes(1).toOffsetDateTime(), null);
        set(ok, "id", 1L); set(ok, "owner", "dono@x.com");
        set(bloqueada, "id", 2L); set(bloqueada, "owner", "dono@x.com");
        when(scheduled.findById(1L)).thenReturn(java.util.Optional.of(ok));
        when(scheduled.findById(2L)).thenReturn(java.util.Optional.of(bloqueada));
        when(scheduled.findByStatusAndSendAtLessThanEqualOrderBySendAtAsc(eq(ScheduledMessage.PENDING), any()))
                .thenReturn(List.of(ok, bloqueada));
        when(messenger.send(gac.getChatJid(), "a")).thenReturn(true);
        when(messenger.send(ana.getChatJid(), "b")).thenReturn(false);
        service.dispatchDue();
        assertEquals(ScheduledMessage.SENT, ok.getStatus());
        assertEquals(ScheduledMessage.FAILED, bloqueada.getStatus());
    }

    static void set(Object o, String field, Object value) {
        try {
            var f = o.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(o, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
