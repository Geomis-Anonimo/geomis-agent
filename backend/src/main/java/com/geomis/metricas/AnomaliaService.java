package com.geomis.metricas;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import com.geomis.metricas.FaixaNormal.Avaliacao;
import com.geomis.metricas.FaixaNormal.Faixa;
import com.geomis.notify.NotificationService;
import com.geomis.tarefas.TarefaService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Detecção de anomalia das séries de infraestrutura (REGRAS.md 22.6). Só o admin as vê e recebe os avisos.
 * A cada leitura: compara com a faixa normal (média ± k desvios do mesmo dia da semana e hora, últimas semanas) ou, com
 * menos de 7 dias de histórico, com os limites fixos; só abre anomalia depois de N minutos seguidos fora.
 */
@Service
public class AnomaliaService {
    private static final Logger log = LoggerFactory.getLogger(AnomaliaService.class);
    static final Duration OBSERVACAO = Duration.ofMinutes(5);

    public record Anomalia(long id, String serie, String no, String rotulo, String unidade, String severidade, String estado,
                           double valor, Double esperado, Double razao, String base, String comparacao, String causa,
                           Instant inicio, Instant silenciadaAte, Long tarefaId, Instant resolvidaEm, Long raizId) {
        Anomalia comRaiz(Long raiz) {
            return new Anomalia(id, serie, no, rotulo, unidade, severidade, estado, valor, esperado, razao, base, comparacao, causa,
                    inicio, silenciadaAte, tarefaId, resolvidaEm, raiz);
        }
    }

    private record Historico(List<Baseline.Hora> horas, Instant desde, Instant carregado) {}

    private final JdbcTemplate jdbc;
    private final InfraStore infra;
    private final MetricasConfig config;
    private final NotificationService avisos;
    private final TarefaService tarefas;
    private final GeomisProperties props;
    private final Persistencia persistencia = new Persistencia();
    private final Map<String, Historico> historicos = new HashMap<>();

    public AnomaliaService(JdbcTemplate jdbc, InfraStore infra, MetricasConfig config, NotificationService avisos,
                           TarefaService tarefas, GeomisProperties props) {
        this.jdbc = jdbc;
        this.infra = infra;
        this.config = config;
        this.avisos = avisos;
        this.tarefas = tarefas;
        this.props = props;
    }

    /**
     * A faixa normal do instante, ou null enquanto ainda está sendo aprendida: menos de N dias de histórico ou menos de
     * N dias comparáveis (mesmo dia da semana e hora; feriado conta como domingo).
     */
    public synchronized Faixa faixaPronta(String serie, Instant quando) {
        Optional<Instant> primeira = infra.primeiraHora(serie);
        long dias = (long) config.num("dias_minimos");
        if (primeira.isEmpty() || primeira.get().isAfter(quando.minus(Duration.ofDays(dias)))) return null;
        int semanas = (int) config.num("semanas");
        Instant desde = quando.minus(Duration.ofDays(semanas * 7L)).truncatedTo(ChronoUnit.HOURS);
        Historico h = historicos.get(serie);
        if (h == null || h.desde().isAfter(desde) || h.carregado().isBefore(Instant.now().minus(Duration.ofMinutes(5)))) {
            // 8 dias a mais: o gráfico pede a faixa de até 7 dias atrás com a mesma carga
            Instant carga = desde.minus(Duration.ofDays(8));
            h = new Historico(infra.horas(serie, carga), carga, Instant.now());
            historicos.put(serie, h);
        }
        int minimo = Math.min((int) config.num("amostras_minimas"), semanas);
        return Baseline.faixa(h.horas(), quando, semanas, minimo, config.zona());
    }

    public boolean aprendendo(String serie, Instant agora) {
        return faixaPronta(serie, agora) == null;
    }

    /** Avalia as leituras de um ciclo. Erro de uma série não impede as outras. */
    public void avaliar(Instant agora, Map<String, Double> valores) {
        double sigmas = config.num("sigmas");
        Duration minimo = Duration.ofMinutes((long) config.num("minutos"));
        // da causa para o efeito (banco → API → cliente): o efeito já encontra a origem aberta e não avisa em dobro
        List<Map.Entry<String, Double>> emOrdem = valores.entrySet().stream()
                .sorted(java.util.Comparator.comparingInt(x -> Series.achar(x.getKey()).map(Cascata::nivel).orElse(Cascata.FORA)))
                .toList();
        for (Map.Entry<String, Double> e : emOrdem) {
            try {
                Series.Serie s = Series.achar(e.getKey()).orElse(null);
                if (s == null) continue;
                Avaliacao a = FaixaNormal.avaliar(e.getValue(), faixaPronta(s.id(), agora), s.fixos(), sigmas, s.regra());
                Series.Volume volume = Series.VOLUME.get(s.id());
                if (a.fora() && volume != null && valores.getOrDefault(volume.serie(), 0.0) < volume.minimo()) {
                    a = new Avaliacao(false, a.base(), a.esperado(), a.razao(), a.acima(), "info");
                }
                boolean confirmada = persistencia.confirmada(s.id(), a.fora(), agora, minimo);
                tratar(s, e.getValue(), a, confirmada, agora);
            } catch (RuntimeException ex) {
                log.warn("Falha ao avaliar {}: {}", e.getKey(), ex.getClass().getSimpleName());
            }
        }
    }

    private void tratar(Series.Serie s, double valor, Avaliacao a, boolean confirmada, Instant agora) {
        Anomalia aberta = ativa(s.id()).orElse(null);
        if (confirmada) {
            String causa = causa(s.id());
            if (aberta == null) {
                long id = jdbc.queryForObject("INSERT INTO metrica_anomalia (serie, no, severidade, estado, valor, esperado, razao, base, causa, inicio) "
                                + "VALUES (?,?,?,'aberta',?,?,?,?,?,?) RETURNING id", Long.class, s.id(), s.no(), a.severidade(), valor,
                        a.esperado(), a.razao(), a.base(), causa, Timestamp.from(agora));
                avisar(id, s, valor, a, causa, agora);
            } else {
                jdbc.update("UPDATE metrica_anomalia SET severidade = ?, estado = 'aberta', valor = ?, esperado = ?, razao = ?, base = ?, causa = ?, resolvida_em = NULL WHERE id = ?",
                        a.severidade(), valor, a.esperado(), a.razao(), a.base(), causa, aberta.id());
                avisar(aberta.id(), s, valor, a, causa, agora);
            }
        } else if (!a.fora() && aberta != null) {
            if ("aberta".equals(aberta.estado())) {
                jdbc.update("UPDATE metrica_anomalia SET estado = 'observando', resolvida_em = ? WHERE id = ?", Timestamp.from(agora), aberta.id());
            } else if (aberta.resolvidaEm() != null && !agora.isBefore(aberta.resolvidaEm().plus(OBSERVACAO))) {
                jdbc.update("UPDATE metrica_anomalia SET estado = 'resolvida' WHERE id = ?", aberta.id());
            }
        }
    }

    /** Aviso pelos canais de Notificações, respeitando o silêncio e o intervalo mínimo entre avisos da mesma anomalia. */
    private void avisar(long id, Series.Serie s, double valor, Avaliacao a, String causa, Instant agora) {
        Map<String, Object> linha = jdbc.queryForMap("SELECT ultimo_aviso, silenciada_ate FROM metrica_anomalia WHERE id = ?", id);
        Timestamp ultimo = (Timestamp) linha.get("ultimo_aviso");
        Timestamp silencio = (Timestamp) linha.get("silenciada_ate");
        if (silencio != null && silencio.toInstant().isAfter(agora)) return;
        long intervalo = (long) config.num("intervalo_aviso_min");
        if (ultimo != null && ultimo.toInstant().plus(Duration.ofMinutes(intervalo)).isAfter(agora)) return;
        if (Cascata.cobertaPelaOrigem(id, listar("ativas"))) return;
        jdbc.update("UPDATE metrica_anomalia SET ultimo_aviso = ? WHERE id = ?", Timestamp.from(agora), id);
        String titulo = "📈 Métricas: " + s.rotulo() + " fora do normal";
        String corpo = "Valor " + fmt(valor) + " " + s.unidade() + " (" + FaixaNormal.comparacao(a) + ")."
                + (causa == null ? "" : " Possível causa: " + causa + ".");
        for (String admin : props.allowedEmailSet()) {
            try {
                Atual.como(admin, () -> avisos.notifyAsync(new NotificationService.Notice(NotificationService.Event.METRICAS, titulo, corpo, "/metricas")));
            } catch (RuntimeException e) {
                log.warn("Não consegui avisar sobre a anomalia: {}", e.getClass().getSimpleName());
            }
        }
    }

    static String fmt(double v) {
        return String.format(java.util.Locale.forLanguageTag("pt-BR"), Math.abs(v) >= 100 ? "%.0f" : "%.1f", v);
    }

    /** Correlação óbvia: outra série relacionada também está com anomalia ativa. */
    String causa(String serie) {
        for (String outra : Series.CAUSAS.getOrDefault(serie, List.of())) {
            Optional<Anomalia> o = ativa(outra);
            if (o.isPresent() && "aberta".equals(o.get().estado())) return o.get().rotulo() + " também está fora do normal";
        }
        return null;
    }

    private Optional<Anomalia> ativa(String serie) {
        return listar("ativas").stream().filter(a -> a.serie().equals(serie)).findFirst();
    }

    /** filtro: ativas (aberta + observando), resolvidas ou todas. Mais recente primeiro. */
    public List<Anomalia> listar(String filtro) {
        String where = "ativas".equals(filtro) ? "WHERE estado <> 'resolvida'" : "resolvidas".equals(filtro) ? "WHERE estado = 'resolvida'" : "";
        return Cascata.agrupar(jdbc.query("SELECT id, serie, severidade, estado, valor, esperado, razao, base, causa, inicio, silenciada_ate, tarefa_id, resolvida_em "
                + "FROM metrica_anomalia " + where + " ORDER BY inicio DESC LIMIT 200", (rs, i) -> {
            Series.Serie s = Series.achar(rs.getString(2)).orElse(new Series.Serie(rs.getString(2), "api", rs.getString(2), "", FaixaNormal.Limites.NENHUM));
            Double esperado = (Double) rs.getObject(6);
            Double razao = (Double) rs.getObject(7);
            double valor = rs.getDouble(5);
            Avaliacao a = new Avaliacao(true, rs.getString(8), esperado == null ? 0 : esperado, razao, esperado == null || valor >= esperado, rs.getString(3));
            Timestamp sil = rs.getTimestamp(11);
            Timestamp res = rs.getTimestamp(13);
            return new Anomalia(rs.getLong(1), s.id(), s.no(), s.rotulo(), s.unidade(), rs.getString(3), rs.getString(4), valor,
                    esperado, razao, rs.getString(8), FaixaNormal.comparacao(a), rs.getString(9), rs.getTimestamp(10).toInstant(),
                    sil == null ? null : sil.toInstant(), (Long) rs.getObject(12), res == null ? null : res.toInstant(), null);
        }));
    }

    public int abertas() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM metrica_anomalia WHERE estado = 'aberta'", Integer.class);
        return n == null ? 0 : n;
    }

    public void silenciar(long id) {
        int n = jdbc.update("UPDATE metrica_anomalia SET silenciada_ate = ? WHERE id = ?", Timestamp.from(Instant.now().plus(1, ChronoUnit.HOURS)), id);
        if (n == 0) throw new BusinessException(HttpStatus.NOT_FOUND, "Anomalia não encontrada.");
    }

    /** Cria a tarefa no board do admin (primeiro squad ativo), com o caminho da tela. Chamar 2x devolve a mesma tarefa. */
    public long criarTarefa(long id) {
        Anomalia a = listar("todas").stream().filter(x -> x.id() == id).findFirst()
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Anomalia não encontrada."));
        if (a.tarefaId() != null) return a.tarefaId();
        var squad = tarefas.listarSquads(false).stream().findFirst()
                .orElseThrow(() -> new BusinessException("Crie um squad no módulo Tarefas antes de criar a tarefa da anomalia."));
        String desc = a.rotulo() + ": " + fmt(a.valor()) + " " + a.unidade() + " (" + a.comparacao() + "). Desde " + a.inicio() + ".";
        var t = tarefas.criar(new TarefaService.TarefaInput(squad.getId(), null, "Anomalia: " + a.rotulo(), desc, "A_FAZER",
                "erro".equals(a.severidade()) ? "ALTA" : "MEDIA", List.of("metricas"), "/metricas", null));
        jdbc.update("UPDATE metrica_anomalia SET tarefa_id = ? WHERE id = ?", t.getId(), id);
        return t.getId();
    }

    /** Para o painel: séries em aprendizado (menos de N dias de histórico). */
    public List<String> emAprendizado(Instant agora) {
        List<String> out = new ArrayList<>();
        for (Series.Serie s : Series.TODAS) if (aprendendo(s.id(), agora)) out.add(s.id());
        return out;
    }
}
