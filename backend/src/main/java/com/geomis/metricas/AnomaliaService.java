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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Detecção de anomalia das séries de infraestrutura (REGRAS.md 22.6). Só o admin as vê e recebe os avisos.
 * A cada leitura: compara com a faixa normal (média ± k desvios do mesmo dia da semana e hora, últimas semanas) e com o
 * limite fixo; só abre anomalia depois de N minutos seguidos fora. A queda a zero tem regra própria ({@link Parada}).
 */
@Service
public class AnomaliaService {
    private static final Logger log = LoggerFactory.getLogger(AnomaliaService.class);

    /**
     * @param severidade gravidade: aviso ou critico
     * @param gravidadeIncidente a do item mais grave do grupo em cascata
     */
    public record Anomalia(long id, String serie, String no, String rotulo, String unidade, String severidade, String estado,
                           double valor, Double esperado, Double razao, String base, String comparacao, String causa,
                           Instant inicio, Instant silenciadaAte, Long tarefaId, Instant resolvidaEm, Long raizId,
                           String gravidadeIncidente, Detalhe detalhe) {
        Anomalia noIncidente(Long raiz, String gravidade) {
            return new Anomalia(id, serie, no, rotulo, unidade, severidade, estado, valor, esperado, razao, base, comparacao, causa,
                    inicio, silenciadaAte, tarefaId, resolvidaEm, raiz, gravidade, detalhe);
        }
    }

    /**
     * @param atual última leitura (null se não há ou se já foi resolvida)
     * @param datas quantas datas comparáveis havia
     * @param fim primeira leitura de volta ao normal (só das resolvidas)
     */
    public record Detalhe(Double atual, Double faixaMin, Double faixaMax, boolean acima, Integer datas, boolean baseFraca,
                          boolean feriado, boolean parada, Instant fim, long duracaoS) {}

    /** O resultado de um ciclo para uma série. */
    private record Leitura(double valor, Avaliacao avaliacao, boolean parada, Double faixaMin, Double faixaMax, int datas, boolean baseFraca) {}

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
        if (Series.ESTADOS.containsKey(serie)) return null; // estado não tem faixa normal
        Optional<Instant> primeira = infra.primeiraHora(serie);
        long dias = (long) config.num("dias_minimos");
        if (primeira.isEmpty() || primeira.get().isAfter(quando.minus(Duration.ofDays(dias)))) return null;
        int semanas = (int) config.num("semanas");
        Baseline.Comparaveis c = comparaveis(serie, quando, semanas);
        return c.datas() < Math.min((int) config.num("amostras_minimas"), semanas) ? null : c.faixa();
    }

    private synchronized Baseline.Comparaveis comparaveis(String serie, Instant quando, int semanas) {
        Instant desde = quando.minus(Duration.ofDays(semanas * 7L)).truncatedTo(ChronoUnit.HOURS);
        Historico h = historicos.get(serie);
        if (h == null || h.desde().isAfter(desde) || h.carregado().isBefore(Instant.now().minus(Duration.ofMinutes(5)))) {
            // 8 dias a mais: o gráfico pede a faixa de até 7 dias atrás com a mesma carga
            Instant carga = desde.minus(Duration.ofDays(8));
            h = new Historico(infra.horas(serie, carga), carga, Instant.now());
            historicos.put(serie, h);
        }
        return Baseline.comparaveis(h.horas(), quando, semanas, config.zona());
    }

    public boolean aprendendo(String serie, Instant agora) {
        return faixaPronta(serie, agora) == null;
    }

    /** Avalia as leituras de um ciclo. Erro de uma série não impede as outras. */
    public void avaliar(Instant agora, Map<String, Double> valores) {
        // da causa para o efeito (banco → API → cliente): o efeito já encontra a origem aberta e não avisa em dobro
        List<Map.Entry<String, Double>> emOrdem = valores.entrySet().stream()
                .sorted(java.util.Comparator.comparingInt(x -> Series.achar(x.getKey()).map(Cascata::nivel).orElse(Cascata.FORA)))
                .toList();
        for (Map.Entry<String, Double> e : emOrdem) {
            try {
                Series.Serie s = Series.achar(e.getKey()).orElse(null);
                if (s == null) continue;
                Series.Estado estado = Series.ESTADOS.get(s.id());
                if (estado != null) avaliarEstado(s, estado, e.getValue(), agora);
                else avaliarSerie(s, e.getValue(), valores, agora);
            } catch (RuntimeException ex) {
                log.warn("Falha ao avaliar {}: {}", e.getKey(), ex.getClass().getSimpleName());
            }
        }
        try {
            // sem chamadas de IA não há latência para medir: a anomalia aberta dela volta ao normal
            if (!valores.containsKey("ia.latencia_ms") && valores.getOrDefault("ia.chamadas_min", -1.0) == 0) {
                persistencia.confirmada("ia.latencia_ms", false, agora, Duration.ZERO);
                ativa("ia.latencia_ms").ifPresent(a -> recuperar(a, agora));
            }
            resumirAvisos(agora);
        } catch (RuntimeException ex) {
            log.warn("Falha no fechamento ou no resumo das anomalias: {}", ex.getClass().getSimpleName());
        }
    }

    private void avaliarSerie(Series.Serie s, double valor, Map<String, Double> valores, Instant agora) {
        double sigmas = config.num("sigmas");
        Faixa faixa = faixaPronta(s.id(), agora);
        Avaliacao a = FaixaNormal.avaliar(valor, faixa, s.fixos(), sigmas, s.regra());
        // o limite fixo vale sempre, mesmo quando a faixa acha o valor normal
        if (faixa != null && s.fixos().max() != null && valor > s.fixos().max()) {
            a = FaixaNormal.avaliar(valor, null, s.fixos(), sigmas);
        }
        Series.Volume volume = Series.VOLUME.get(s.id());
        if (a.fora() && volume != null && valores.getOrDefault(volume.serie(), 0.0) < volume.minimo()) {
            a = new Avaliacao(false, a.base(), a.esperado(), a.razao(), a.acima(), "info");
        }
        boolean fora = persistencia.confirmada(s.id(), a.fora(), agora, Duration.ofMinutes((long) config.num("minutos")));
        Anomalia aberta = ativa(s.id()).orElse(null);

        // parada (queda a zero)
        String chave = "parada:" + s.id();
        String parametro = Parada.MINIMO_ESPERADO.get(s.id());
        double minimoEsperado = parametro == null ? 0 : config.num(parametro);
        boolean zero = minimoEsperado > 0 && valor <= config.num("parada_quase_zero");
        // aberta e ainda zerada continua, mesmo que a hora já seja de pouco movimento: só o movimento de volta encerra
        boolean segue = zero && aberta != null && aberta.detalhe().parada() && "aberta".equals(aberta.estado());
        boolean candidata = zero && (faixa != null ? faixa.media() > minimoEsperado
                : Parada.horarioComercial(agora, config.zona(), (int) config.num("comercial_inicio"), (int) config.num("comercial_fim"))
                && infra.teveMovimento(s.id(), agora.minus(Duration.ofDays(7)), config.num("parada_quase_zero")));
        Duration espera = Duration.ofMinutes((long) config.num(faixa != null ? "parada_minutos" : "parada_base_fraca_minutos"));
        boolean parada = persistencia.confirmada(chave, candidata, agora, espera) || segue;

        if (parada) {
            Double razao = faixa == null || faixa.media() == 0 ? null : valor / faixa.media();
            Avaliacao p = new Avaliacao(true, faixa != null ? "faixa" : "limite", faixa != null ? faixa.media() : 0, razao, false, "erro");
            abrir(s, leitura(s, valor, p, true, faixa, agora), aberta, persistencia.desde(chave), agora);
        } else if (fora) {
            abrir(s, leitura(s, valor, a, false, faixa, agora), aberta, persistencia.desde(s.id()), agora);
        } else if (aberta != null) {
            if (a.fora()) {
                // voltou a sair enquanto observava: a contagem dos minutos dentro da faixa recomeça
                if ("observando".equals(aberta.estado())) {
                    jdbc.update("UPDATE metrica_anomalia SET estado = 'aberta', resolvida_em = NULL WHERE id = ?", aberta.id());
                }
            } else if (!candidata) {
                recuperar(aberta, agora);
            }
        }
    }

    /** Sonda de estado (conexão do WhatsApp, saúde da API e do banco): zero por N minutos seguidos é crítico. */
    private void avaliarEstado(Series.Serie s, Series.Estado estado, double valor, Instant agora) {
        Anomalia aberta = ativa(s.id()).orElse(null);
        boolean ruim = valor < 1;
        boolean conta = ruim && (!estado.exigeAntes() || aberta != null || infra.teveMovimento(s.id(), agora.minus(Duration.ofDays(7)), 0));
        if (persistencia.confirmada(s.id(), conta, agora, Duration.ofMinutes((long) config.num("estado_minutos")))) {
            Avaliacao a = new Avaliacao(true, "estado", 1, null, false, "erro");
            abrir(s, new Leitura(valor, a, false, null, null, 0, false), aberta, persistencia.desde(s.id()), agora);
        } else if (aberta != null) {
            if (!ruim) {
                recuperar(aberta, agora);
            } else if ("observando".equals(aberta.estado())) {
                jdbc.update("UPDATE metrica_anomalia SET estado = 'aberta', resolvida_em = NULL WHERE id = ?", aberta.id());
            }
        }
    }

    private Leitura leitura(Series.Serie s, double valor, Avaliacao a, boolean parada, Faixa faixa, Instant agora) {
        Double min = null, max = null;
        if (faixa != null) {
            double d = config.num("sigmas") * FaixaNormal.desvioEfetivo(faixa, s.regra());
            min = s.regra().direcao() == FaixaNormal.Direcao.ACIMA ? 0 : Math.max(0, faixa.media() - d);
            max = Math.max(faixa.media() + d, s.regra().minimo());
        }
        int datas = comparaveis(s.id(), agora, (int) config.num("semanas")).datas();
        return new Leitura(valor, a, parada, min, max, datas, faixa == null);
    }

    private void abrir(Series.Serie s, Leitura l, Anomalia aberta, Instant desde, Instant agora) {
        Avaliacao a = l.avaliacao();
        String gravidade = Gravidade.de(a.base(), l.parada());
        String causa = causa(s.id());
        Double esperado = l.parada() && l.baseFraca() ? null : a.esperado();
        long id;
        if (aberta == null) {
            Instant inicio = desde == null ? agora : desde;
            id = jdbc.queryForObject("INSERT INTO metrica_anomalia (serie, no, severidade, estado, valor, esperado, razao, base, causa, inicio, "
                            + "faixa_min, faixa_max, datas, base_fraca, feriado, parada) VALUES (?,?,?,'aberta',?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id",
                    Long.class, s.id(), s.no(), gravidade, l.valor(), esperado, a.razao(), a.base(), causa, Timestamp.from(inicio),
                    l.faixaMin(), l.faixaMax(), l.datas(), l.baseFraca(), Feriados.eh(inicio.atZone(config.zona()).toLocalDate()), l.parada());
        } else {
            id = aberta.id();
            // o incidente guarda a maior gravidade que já teve
            gravidade = Gravidade.maior(gravidade, aberta.severidade());
            jdbc.update("UPDATE metrica_anomalia SET severidade = ?, estado = 'aberta', valor = ?, esperado = ?, razao = ?, base = ?, causa = ?, "
                            + "faixa_min = ?, faixa_max = ?, datas = ?, base_fraca = ?, parada = ?, resolvida_em = NULL WHERE id = ?",
                    gravidade, l.valor(), esperado, a.razao(), a.base(), causa, l.faixaMin(), l.faixaMax(), l.datas(), l.baseFraca(), l.parada(), id);
        }
        if (Gravidade.CRITICO.equals(gravidade)) avisar(id, s, l, causa, agora);
    }

    /** Uma leitura normal: passa a observar e resolve depois de N minutos seguidos assim. */
    private void recuperar(Anomalia aberta, Instant agora) {
        if ("aberta".equals(aberta.estado())) {
            jdbc.update("UPDATE metrica_anomalia SET estado = 'observando', resolvida_em = ? WHERE id = ?", Timestamp.from(agora), aberta.id());
        } else if (aberta.resolvidaEm() != null
                && !agora.isBefore(aberta.resolvidaEm().plus(Duration.ofMinutes((long) config.num("fechamento_minutos"))))) {
            jdbc.update("UPDATE metrica_anomalia SET estado = 'resolvida' WHERE id = ?", aberta.id());
        }
    }

    private Set<Long> jaAvisadas() {
        return new HashSet<>(jdbc.queryForList("SELECT id FROM metrica_anomalia WHERE estado <> 'resolvida' AND ultimo_aviso IS NOT NULL", Long.class));
    }

    /** Aviso na hora (só crítico), respeitando o silêncio e o intervalo mínimo entre avisos da mesma anomalia. */
    private void avisar(long id, Series.Serie s, Leitura l, String causa, Instant agora) {
        Map<String, Object> linha = jdbc.queryForMap("SELECT ultimo_aviso, silenciada_ate FROM metrica_anomalia WHERE id = ?", id);
        Timestamp ultimo = (Timestamp) linha.get("ultimo_aviso");
        Timestamp silencio = (Timestamp) linha.get("silenciada_ate");
        if (silencio != null && silencio.toInstant().isAfter(agora)) return;
        long intervalo = (long) config.num("intervalo_aviso_min");
        if (ultimo != null && ultimo.toInstant().plus(Duration.ofMinutes(intervalo)).isAfter(agora)) return;
        if (Cascata.cobertaPeloIncidente(id, listar("ativas"), jaAvisadas())) return;
        jdbc.update("UPDATE metrica_anomalia SET ultimo_aviso = ? WHERE id = ?", Timestamp.from(agora), id);
        Series.Estado estado = Series.ESTADOS.get(s.id());
        String titulo = "🚨 Métricas: " + s.rotulo() + (estado != null ? ": " + estado.ruim() : l.parada() ? " parou" : " em nível crítico");
        String corpo = (estado != null ? "Há " + (long) config.num("estado_minutos") + " min ou mais " + estado.ruim() + "."
                : "Valor " + fmt(l.valor()) + " " + s.unidade() + " (" + (l.parada() ? "parado" : FaixaNormal.comparacao(l.avaliacao())) + ").")
                + (causa == null ? "" : " Possível causa: " + causa + ".");
        enviar(titulo, corpo);
    }

    /** Os avisos não notificam um por um: juntam-se num resumo, no máximo um a cada N horas (0 = só na tela). */
    private void resumirAvisos(Instant agora) {
        long horas = (long) config.num("resumo_avisos_horas");
        if (horas == 0) return;
        Timestamp corte = Timestamp.from(agora.minus(Duration.ofHours(horas)));
        List<Long> pendentes = jdbc.queryForList("SELECT id FROM metrica_anomalia WHERE severidade = 'aviso' AND resumido_em IS NULL "
                + "AND (silenciada_ate IS NULL OR silenciada_ate <= ?) ORDER BY inicio", Long.class, Timestamp.from(agora));
        if (pendentes.isEmpty()) return;
        // espera o mais antigo completar a janela e nunca manda dois resumos dentro dela
        Integer cedo = jdbc.queryForObject("SELECT count(*) FROM metrica_anomalia WHERE severidade = 'aviso' AND (resumido_em > ? "
                + "OR (id = ? AND inicio > ?))", Integer.class, corte, pendentes.get(0), corte);
        if (cedo != null && cedo > 0) return;
        List<Anomalia> todas = listar("todas");
        List<Anomalia> itens = todas.stream().filter(a -> pendentes.contains(a.id()))
                .filter(a -> !Gravidade.CRITICO.equals(a.gravidadeIncidente())) // o crítico do grupo já avisou
                .toList();
        for (Long id : pendentes) jdbc.update("UPDATE metrica_anomalia SET resumido_em = ? WHERE id = ?", Timestamp.from(agora), id);
        if (itens.isEmpty()) return;
        String corpo = itens.stream().limit(10)
                .map(a -> "• " + a.rotulo() + ": " + medida(a)
                        + ("resolvida".equals(a.estado()) ? ", já resolvido" : ""))
                .collect(Collectors.joining("\n"))
                + (itens.size() > 10 ? "\n… e mais " + (itens.size() - 10) + "." : "");
        enviar("📈 Métricas: resumo de " + itens.size() + (itens.size() == 1 ? " aviso" : " avisos"), corpo);
    }

    private void enviar(String titulo, String corpo) {
        for (String admin : props.allowedEmailSet()) {
            try {
                Atual.como(admin, () -> avisos.notifyAsync(new NotificationService.Notice(NotificationService.Event.METRICAS, titulo, corpo, "/metricas")));
            } catch (RuntimeException e) {
                log.warn("Não consegui avisar sobre a anomalia: {}", e.getClass().getSimpleName());
            }
        }
    }

    private static String medida(Anomalia a) {
        return Series.ESTADOS.containsKey(a.serie()) ? a.comparacao() : fmt(a.valor()) + " " + a.unidade() + " (" + a.comparacao() + ")";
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
        Instant agora = Instant.now();
        Map<String, Double> atuais = new HashMap<>();
        return Cascata.agrupar(jdbc.query("SELECT id, serie, severidade, estado, valor, esperado, razao, base, causa, inicio, silenciada_ate, tarefa_id, resolvida_em, "
                + "faixa_min, faixa_max, datas, base_fraca, feriado, parada FROM metrica_anomalia " + where + " ORDER BY inicio DESC LIMIT 200", (rs, i) -> {
            Series.Serie s = Series.achar(rs.getString(2)).orElse(new Series.Serie(rs.getString(2), "api", rs.getString(2), "", FaixaNormal.Limites.NENHUM));
            String estado = rs.getString(4);
            Double esperado = (Double) rs.getObject(6);
            Double razao = (Double) rs.getObject(7);
            double valor = rs.getDouble(5);
            boolean parada = rs.getBoolean(19);
            boolean acima = !parada && (esperado == null || valor >= esperado);
            Avaliacao a = new Avaliacao(true, rs.getString(8), esperado == null ? 0 : esperado, razao, acima, "info");
            Instant inicio = rs.getTimestamp(10).toInstant();
            Timestamp sil = rs.getTimestamp(11);
            Timestamp res = rs.getTimestamp(13);
            Instant resolvidaEm = res == null ? null : res.toInstant();
            boolean resolvida = "resolvida".equals(estado);
            Instant fim = resolvida ? resolvidaEm : null;
            Double atual = resolvida ? null : atuais.computeIfAbsent(s.id(),
                    k -> infra.ultimo(k, agora.minus(Duration.ofMinutes(3))).map(InfraStore.Ponto::valor).orElse(null));
            Detalhe d = new Detalhe(atual, (Double) rs.getObject(14), (Double) rs.getObject(15), acima, (Integer) rs.getObject(16),
                    rs.getBoolean(17), rs.getBoolean(18), parada, fim,
                    Math.max(0, Duration.between(inicio, fim == null ? agora : fim).toSeconds()));
            return new Anomalia(rs.getLong(1), s.id(), s.no(), s.rotulo(), s.unidade(), rs.getString(3), estado, valor,
                    esperado, razao, rs.getString(8), Series.ESTADOS.containsKey(s.id()) ? Series.ESTADOS.get(s.id()).ruim()
                            : parada ? "parado (sem movimento)" : FaixaNormal.comparacao(a), rs.getString(9), inicio,
                    sil == null ? null : sil.toInstant(), (Long) rs.getObject(12), resolvidaEm, null, rs.getString(3), d);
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
        String desc = a.rotulo() + ": " + medida(a) + ". Desde " + a.inicio() + ".";
        var t = tarefas.criar(new TarefaService.TarefaInput(squad.getId(), null, "Anomalia: " + a.rotulo(), desc, "A_FAZER",
                Gravidade.CRITICO.equals(a.severidade()) ? "ALTA" : "MEDIA", List.of("metricas"), "/metricas", null));
        jdbc.update("UPDATE metrica_anomalia SET tarefa_id = ? WHERE id = ?", t.getId(), id);
        return t.getId();
    }

    /** Para o painel: séries em aprendizado (menos de N dias de histórico). */
    public List<String> emAprendizado(Instant agora) {
        List<String> out = new ArrayList<>();
        for (Series.Serie s : Series.TODAS) if (!Series.ESTADOS.containsKey(s.id()) && aprendendo(s.id(), agora)) out.add(s.id());
        return out;
    }
}
