package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.common.Text;
import com.geomis.monitor.MentionNumbers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Escrita do agente fora do grupo dele (WhatsApp → Escrita do agente):
 * conversas liberadas pelo dono, envio na hora ou agendado. Quem decide se pode enviar
 * é sempre a {@link SendPolicy}, conferida de novo no momento do envio.
 */
@Service
public class OutboundService {
    private static final Logger log = LoggerFactory.getLogger(OutboundService.class);
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    static final int MAX_TARGETS = 50;
    static final Duration MAX_AHEAD = Duration.ofDays(30);
    static final Duration LATE_TOLERANCE = Duration.ofMinutes(15);
    private static final Pattern HHMM = Pattern.compile("^(\\d{1,2})[:h](\\d{2})?$");
    private static final DateTimeFormatter SHOW = DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm");

    private final WriteTargetRepository targets;
    private final ScheduledMessageRepository scheduled;
    private final AgentMessenger messenger;
    private final GroupDirectory groups;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired // dois construtores: o Spring precisa saber qual usar
    public OutboundService(WriteTargetRepository targets, ScheduledMessageRepository scheduled,
                           AgentMessenger messenger, GroupDirectory groups) {
        this(targets, scheduled, messenger, groups, Clock.system(ZONE));
    }

    OutboundService(WriteTargetRepository targets, ScheduledMessageRepository scheduled,
                    AgentMessenger messenger, GroupDirectory groups, Clock clock) {
        this.targets = targets;
        this.scheduled = scheduled;
        this.messenger = messenger;
        this.groups = groups;
        this.clock = clock;
    }

    // ---------- conversas liberadas ----------

    public List<WriteTarget> targets() {
        return targets.findAllByOrderByChatNameAsc();
    }

    /** Libera um grupo (pelo JID da lista da Evolution) ou um contato (pelo número). */
    @Transactional
    public WriteTarget addTarget(boolean group, String value, String label) {
        if (targets.count() >= MAX_TARGETS) throw new BusinessException("No máximo " + MAX_TARGETS + " conversas.");
        WriteTarget t;
        if (group) {
            EvolutionClient.Group g = groups.find(value).or(() -> groups.refresh(value))
                    .orElseThrow(() -> new BusinessException("Grupo não encontrado no WhatsApp conectado."));
            t = new WriteTarget(g.jid(), g.name(), true);
        } else {
            String digits = MentionNumbers.normalize(List.of(value == null ? "" : value)).stream().findFirst()
                    .orElseThrow(() -> new BusinessException("Informe o número com DDI e DDD."));
            String name = label == null || label.isBlank() ? "+" + digits : label.strip();
            t = new WriteTarget(digits + "@s.whatsapp.net", name.length() > 200 ? name.substring(0, 200) : name, false);
        }
        if (targets.existsByChatJid(t.getChatJid())) throw new BusinessException("\"" + t.getChatName() + "\" já está liberada.");
        return targets.save(t);
    }

    /** Tira a escrita da conversa e cancela o que estava agendado para ela. */
    @Transactional
    public void removeTarget(long id) {
        WriteTarget t = targets.findById(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Conversa não encontrada."));
        scheduled.findByStatusAndChatJid(ScheduledMessage.PENDING, t.getChatJid()).forEach(ScheduledMessage::cancel);
        targets.delete(t);
    }

    /** Acha a conversa liberada pelo nome (sem acento/maiúscula) ou pelo número. Só procura entre as liberadas. */
    public WriteTarget resolve(String query) {
        List<WriteTarget> all = targets();
        if (all.isEmpty()) {
            throw new BusinessException("Nenhuma conversa liberada para escrita. O dono libera em WhatsApp → Escrita do agente.");
        }
        String q = Text.fold(query == null ? "" : query).strip();
        String digits = query == null ? "" : query.replaceAll("\\D", "");
        if (digits.length() >= 10) {
            for (WriteTarget t : all) {
                for (String v : MentionNumbers.variants(digits)) if (t.getChatJid().startsWith(v + "@")) return t;
            }
        }
        List<WriteTarget> exact = all.stream().filter(t -> Text.fold(t.getChatName()).equals(q)).toList();
        if (exact.size() == 1) return exact.get(0);
        List<WriteTarget> partial = q.isEmpty() ? List.of() : all.stream().filter(t -> Text.fold(t.getChatName()).contains(q)).toList();
        if (partial.size() == 1) return partial.get(0);
        String names = String.join(", ", all.stream().map(t -> "\"" + t.getChatName() + "\"").toList());
        if (partial.size() > 1) throw new BusinessException("Mais de uma conversa combina com \"" + query + "\". Liberadas: " + names + ".");
        throw new BusinessException("\"" + query + "\" não está entre as conversas liberadas para escrita: " + names
                + ". O dono pode liberar outras em WhatsApp → Escrita do agente.");
    }

    // ---------- envio ----------

    /**
     * Envia agora (quando = vazio ou já passou) ou agenda. Devolve o texto para o agente.
     * Horário já passado só acontece quando a aprovação chega depois: aí envia na hora e avisa.
     */
    @Transactional
    public String sendOrSchedule(String conversa, String text, String quando, String conversationId) {
        if (text == null || text.isBlank()) throw new BusinessException("Informe o texto da mensagem.");
        if (text.length() > 2000) throw new BusinessException("Mensagem longa demais (máx. 2.000 caracteres).");
        WriteTarget t = resolve(conversa);
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime at = parseWhen(quando, now);
        if (at == null || !at.isAfter(now.plusSeconds(30))) {
            boolean ok = messenger.send(t.getChatJid(), text.strip());
            String late = at != null && at.isBefore(now.minusMinutes(1)) ? " (o horário pedido já tinha passado; enviei agora)" : "";
            return ok ? "Mensagem enviada em \"" + t.getChatName() + "\"" + late + "."
                    : "Erro: a mensagem não foi enviada (sem permissão ou WhatsApp indisponível).";
        }
        ScheduledMessage m = scheduled.save(new ScheduledMessage(t, text.strip(), at.toOffsetDateTime(), conversationId));
        return "Agendado (#" + m.getId() + "): \"" + t.getChatName() + "\" em " + at.format(SHOW) + ".";
    }

    /**
     * "AAAA-MM-DDTHH:MM", "AAAA-MM-DD HH:MM" ou só "HH:MM" (hoje), no fuso do dono. Vazio = agora.
     * Só "HH:MM" que já passou hoje é erro (não adivinha que é amanhã).
     */
    ZonedDateTime parseWhen(String quando, ZonedDateTime now) {
        if (quando == null || quando.isBlank()) return null;
        String s = quando.strip();
        ZonedDateTime at;
        var m = HHMM.matcher(s);
        if (m.matches()) {
            int h = Integer.parseInt(m.group(1)), min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (h > 23 || min > 59) throw new BusinessException("Horário inválido: \"" + s + "\".");
            at = now.toLocalDate().atTime(h, min).atZone(ZONE);
            if (at.isBefore(now.minus(LATE_TOLERANCE))) {
                throw new BusinessException(String.format("%02d:%02d já passou hoje. Informe a data (AAAA-MM-DDTHH:MM).", h, min));
            }
            return at;
        }
        String iso = s.replace(' ', 'T');
        if (iso.length() == 16) iso += ":00";
        try {
            at = LocalDateTime.parse(iso).atZone(ZONE);
        } catch (DateTimeParseException e) {
            throw new BusinessException("Não entendi o horário \"" + s + "\". Use AAAA-MM-DDTHH:MM (horário de Brasília).");
        }
        if (at.isAfter(now.plus(MAX_AHEAD))) throw new BusinessException("Agendamento no máximo 30 dias à frente.");
        // Passado só é aceito por pouco tempo: cobre a aprovação que chega depois do horário (expira em 10 min)
        if (at.isBefore(now.minus(LATE_TOLERANCE))) {
            throw new BusinessException("Esse horário já passou (" + at.format(SHOW) + "). Informe um horário futuro.");
        }
        return at;
    }

    public List<ScheduledMessage> pending() {
        return scheduled.findByStatusOrderBySendAtAsc(ScheduledMessage.PENDING);
    }

    public List<ScheduledMessage> recent(int limit) {
        return scheduled.findAllByOrderByCreatedAtDesc(PageRequest.of(0, Math.min(Math.max(limit, 1), 100)));
    }

    @Transactional
    public ScheduledMessage cancel(long id) {
        ScheduledMessage m = scheduled.findById(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Agendamento #" + id + " não existe."));
        if (!m.isPending()) throw new BusinessException("Agendamento #" + id + " não está mais pendente.");
        m.cancel();
        return m;
    }

    /** Envia o que venceu. A permissão é conferida de novo no AgentMessenger (pode ter sido tirada). */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void dispatchDue() {
        // Sem transação aqui de propósito: a lista é de todos os usuários (sistema), mas cada envio roda
        // como o dono do agendamento, com as permissões e o WhatsApp dele (REGRAS.md 19).
        for (ScheduledMessage due : scheduled.findByStatusAndSendAtLessThanEqualOrderBySendAtAsc(
                ScheduledMessage.PENDING, OffsetDateTime.now(clock))) {
            try {
                com.geomis.usuarios.Atual.como(due.getOwner(), () -> dispatchOne(due.getId()));
            } catch (Exception e) {
                log.warn("Agendamento #{} falhou: {}", due.getId(), e.getClass().getSimpleName());
            }
        }
    }

    void dispatchOne(long id) {
        ScheduledMessage m = scheduled.findById(id).orElse(null);
        if (m == null || !m.isPending()) return;
        if (messenger.send(m.getChatJid(), m.getText())) {
            m.sent();
        } else {
            m.failed("Não enviada: conversa sem permissão de escrita ou WhatsApp indisponível.");
            log.warn("Agendamento #{} não enviado", m.getId());
        }
        scheduled.save(m);
    }
}
