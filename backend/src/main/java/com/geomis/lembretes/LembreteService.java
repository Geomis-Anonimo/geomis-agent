package com.geomis.lembretes;

import com.geomis.usuarios.Atual;
import com.geomis.common.BusinessException;
import com.geomis.notify.NotificationService;
import com.geomis.tools.MiniJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lembretes migrados da API antiga. Mesmas regras: antecedência padrão de 5 min, job a cada minuto,
 * nova tentativa até 10 min depois do horário e então EXPIRADO. O aviso sai pelos canais
 * escolhidos na tela de Notificações (Discord, WhatsApp, push).
 */
@Service
public class LembreteService {
    private static final Logger log = LoggerFactory.getLogger(LembreteService.class);
    static final Duration JANELA = Duration.ofMinutes(1);
    static final Duration TOLERANCIA = Duration.ofMinutes(10);

    public record Input(String titulo, String descricao, String mensagem, Recorrencia recorrencia,
                        Integer antecedenciaMin, String contextoMd, List<Aviso.Participante> participantes) {}

    private final LembreteRepository repo;
    private final LembreteDisparoRepository disparos;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public LembreteService(LembreteRepository repo, LembreteDisparoRepository disparos,
                           NotificationService notifications, TransactionTemplate tx) {
        this(repo, disparos, notifications, tx, Clock.systemUTC());
    }

    LembreteService(LembreteRepository repo, LembreteDisparoRepository disparos,
                    NotificationService notifications, TransactionTemplate tx, Clock clock) {
        this.repo = repo;
        this.disparos = disparos;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
    }

    ZonedDateTime agora() {
        return ZonedDateTime.now(clock).withZoneSameInstant(Recorrencia.FUSO);
    }

    @Transactional
    public Lembrete criar(Input in) {
        Lembrete l = new Lembrete(in.titulo());
        aplicar(l, in);
        return repo.save(l);
    }

    @Transactional
    public Lembrete atualizar(long id, Input in) {
        Lembrete l = get(id);
        aplicar(l, in);
        return l;
    }

    @Transactional
    public void remover(long id) {
        repo.delete(get(id));
    }

    @Transactional
    public Lembrete ativar(long id, boolean ativo) {
        Lembrete l = get(id);
        if (ativo) {
            l.agendar(agora());
            if (!l.isAtivo()) throw new BusinessException("Esse lembrete único já passou. Edite a data para reativar.");
        } else {
            l.desativar();
        }
        return l;
    }

    public Lembrete get(long id) {
        return repo.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Lembrete #" + id + " não existe."));
    }

    public List<Lembrete> listar(Boolean ativo) {
        return ativo == null ? repo.findAllByOrderByAtivoDescProximaOcorrenciaAsc() : repo.findByAtivoOrderByProximaOcorrenciaAsc(ativo);
    }

    /** Envia o aviso agora, sem mexer no lembrete. */
    public boolean testar(long id) {
        Lembrete l = get(id);
        NotificationService.Delivery d = notifications.send(notice(l, l.getProximaOcorrencia() == null
                ? agora() : l.getProximaOcorrencia().atZoneSameInstant(Recorrencia.FUSO)));
        if (d.attempted() == 0) throw new BusinessException("Nenhum canal de aviso configurado para lembretes.");
        return d.delivered() > 0;
    }

    /** Na subida: lembretes ativos sem agenda (ex.: vindos da API antiga) ganham a próxima ocorrência. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void reagendarSemDisparo() {
        tx.executeWithoutResult(t -> {
            for (Lembrete l : repo.findByAtivoOrderByProximaOcorrenciaAsc(true)) {
                if (l.getProximoDisparo() == null) {
                    l.agendar(agora());
                    repo.save(l);
                }
            }
        });
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 20_000)
    public void dispararVencidos() {
        ZonedDateTime agora = agora();
        for (Lembrete l : repo.findByAtivoTrueAndProximoDisparoLessThanEqual(agora.plus(JANELA).toOffsetDateTime())) {
            try {
                // roda como o dono: o aviso vai para os canais dele (Discord, WhatsApp, push)
                Atual.como(l.getOwner(), () -> processar(l.getId(), agora));
            } catch (Exception e) {
                log.warn("Lembrete #{} falhou: {}", l.getId(), e.getClass().getSimpleName());
            }
        }
    }

    void processar(long id, ZonedDateTime agora) {
        Lembrete l = repo.findById(id).orElse(null);
        if (l == null || !l.isAtivo() || l.getProximaOcorrencia() == null) return;
        ZonedDateTime ocorrencia = l.getProximaOcorrencia().atZoneSameInstant(Recorrencia.FUSO);
        OffsetDateTime oc = ocorrencia.toOffsetDateTime();

        String status;
        String detalhe = null;
        if (disparos.existsByLembreteIdAndOcorrencia(id, oc)) {
            status = null; // já avisado (ex.: reinício no meio): só avança
        } else if (agora.isAfter(ocorrencia.plus(TOLERANCIA))) {
            status = "EXPIRADO";
            detalhe = "Nenhum canal respondeu até 10 min depois do horário";
        } else {
            NotificationService.Delivery d = notifications.send(notice(l, ocorrencia));
            if (!d.anyDelivered()) return; // tenta de novo no próximo minuto
            status = "ENVIADO";
            detalhe = d.delivered() + "/" + d.attempted() + " canais";
        }

        String st = status;
        String det = detalhe;
        tx.executeWithoutResult(t -> {
            Lembrete fresh = repo.findById(id).orElseThrow();
            if (st != null) disparos.save(new LembreteDisparo(id, oc, st, det));
            fresh.agendar(ocorrencia); // próxima depois desta ocorrência; única é encerrada
            repo.save(fresh);
        });
    }

    NotificationService.Notice notice(Lembrete l, ZonedDateTime ocorrencia) {
        String titulo = Aviso.titulo(l.getTitulo(), ocorrencia, agora());
        String corpo = Aviso.corpo(l.getMensagem(), l.getDescricao(), participantes(l.getParticipantesJson()), l.getContextoMd());
        return new NotificationService.Notice(NotificationService.Event.LEMBRETE, titulo,
                corpo.isEmpty() ? titulo : titulo + "\n" + corpo, "/lembretes");
    }

    private void aplicar(Lembrete l, Input in) {
        String titulo = in.titulo() == null ? "" : in.titulo().trim();
        if (titulo.isEmpty() || titulo.length() > 200) throw new BusinessException("Informe um título de até 200 caracteres.");
        if (in.recorrencia() == null) throw new BusinessException("Informe a recorrência.");
        Recorrencia r;
        try {
            r = in.recorrencia().validar();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
        int antecedencia = in.antecedenciaMin() == null ? 5 : in.antecedenciaMin();
        if (antecedencia < 0 || antecedencia > 10080) throw new BusinessException("Antecedência deve ser de 0 a 10080 minutos.");
        if ("UNICA".equals(r.tipo()) && !r.dataHora().atZone(Recorrencia.FUSO).isAfter(agora())) {
            throw new BusinessException("A data do lembrete já passou.");
        }
        String contexto = trim(in.contextoMd(), 500);
        l.aplicar(titulo, trim(in.descricao(), 4000), trim(in.mensagem(), 4000), r, antecedencia, contexto,
                participantesJson(in.participantes()));
        l.agendar(agora());
    }

    static String participantesJson(List<Aviso.Participante> ps) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (ps != null) {
            for (Aviso.Participante p : ps) {
                if (p == null || p.nome() == null || p.nome().isBlank() || out.size() >= 30) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("nome", trim(p.nome(), 80));
                if (p.detalhe() != null && !p.detalhe().isBlank()) m.put("detalhe", trim(p.detalhe(), 120));
                out.add(m);
            }
        }
        return MiniJson.stringify(out);
    }

    public static List<Aviso.Participante> participantes(String json) {
        List<Aviso.Participante> out = new ArrayList<>();
        try {
            if (MiniJson.parse(json) instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m && m.get("nome") instanceof String n) {
                        out.add(new Aviso.Participante(n, m.get("detalhe") instanceof String d ? d : null));
                    }
                }
            }
        } catch (IllegalArgumentException ignored) {
            // JSON antigo estragado: sem participantes
        }
        return out;
    }

    static String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }
}
