package com.geomis.noticias;

import com.geomis.noticias.NoticiaStore.Fonte;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A busca diária de feeds (REGRAS.md 23.3 e 23.4). Uma fonte com erro não interrompe as outras. Roda em thread própria
 * (nunca no agendador do Spring, para não atrasar lembretes). Uma busca por vez.
 */
@Service
public class BuscaService {
    private static final Logger log = LoggerFactory.getLogger(BuscaService.class);
    static final Duration INTERVALO_MANUAL = Duration.ofMinutes(2);

    /** Resultado do teste/ingestão de uma fonte. {@code estado} segue as colunas de noticia_fonte. */
    public record Teste(boolean ok, String estado, int itens, int novas, String mensagem) {}

    private final NoticiaStore store;
    private final NoticiasConfig config;
    private final FeedFetcher fetcher;
    private final AvisoService avisos;
    private final AtomicBoolean rodando = new AtomicBoolean();
    private final AtomicReference<Instant> ultimoPedido = new AtomicReference<>(Instant.EPOCH);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "noticias-diaria");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    public BuscaService(NoticiaStore store, NoticiasConfig config, AvisoService avisos) {
        this(store, config, FeedFetcher.padrao(), avisos);
    }

    BuscaService(NoticiaStore store, NoticiasConfig config, FeedFetcher fetcher, AvisoService avisos) {
        this.store = store;
        this.config = config;
        this.fetcher = fetcher;
        this.avisos = avisos;
    }

    public boolean buscando() {
        return rodando.get();
    }

    // ---------- uma fonte ----------

    /** Baixa, lê e grava os itens novos de uma fonte e anota o estado dela. Nunca lança. */
    public Teste buscarFonte(Fonte f) {
        Instant agora = Instant.now();
        Teste t;
        FeedFetcher.Resultado r = fetcher.buscar(f.url());
        if (r.estado() != FeedFetcher.Estado.OK) {
            String estado = switch (r.estado()) {
                case BLOQUEADO -> "bloqueado";
                case LIMITADO -> "limitado";
                default -> "erro";
            };
            t = new Teste(false, estado, 0, 0, r.mensagem());
        } else {
            try {
                List<FeedParser.Item> itens = FeedParser.ler(r.corpo(), agora);
                Instant corte = agora.minus(Duration.ofDays(config.retencaoDias()));
                int novas = store.gravar(f.id(), itens, agora, corte);
                t = itens.isEmpty()
                        ? new Teste(true, "aviso", 0, 0, "O feed respondeu, mas sem itens.")
                        : new Teste(true, "ok", itens.size(), novas, null);
            } catch (FeedParser.FeedInvalido e) {
                t = new Teste(false, "erro", 0, 0, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Falha ao gravar notícias da fonte {}: {}", f.id(), e.getClass().getSimpleName());
                t = new Teste(false, "erro", 0, 0, "Falha ao gravar as notícias desta fonte.");
            }
        }
        try {
            store.registrarBuscaDaFonte(f.id(), t.estado(), t.mensagem(), t.itens(), agora);
        } catch (RuntimeException e) {
            log.warn("Falha ao anotar o estado da fonte {}: {}", f.id(), e.getClass().getSimpleName());
        }
        return t;
    }

    // ---------- a busca completa ----------

    /** Busca todas as fontes ativas, aplica a retenção e manda os avisos. Devolve false se já havia uma busca rodando. */
    public boolean executar() {
        if (!rodando.compareAndSet(false, true)) return false;
        try {
            Instant inicio = Instant.now();
            int ok = 0, total = 0;
            for (Fonte f : store.fontes()) {
                if (!f.ativa()) continue;
                total++;
                try {
                    if (buscarFonte(f).ok()) ok++;
                } catch (RuntimeException e) {
                    log.warn("Fonte {} falhou: {}", f.id(), e.getClass().getSimpleName()); // as outras seguem
                }
            }
            try {
                int apagadas = store.apagarAntigas(inicio.minus(Duration.ofDays(config.retencaoDias())));
                if (apagadas > 0) log.info("Notícias: {} antigas apagadas (favoritas ficam).", apagadas);
            } catch (RuntimeException e) {
                log.warn("Retenção de notícias falhou: {}", e.getClass().getSimpleName());
            }
            config.registrarBusca(Instant.now());
            try {
                avisos.avisarNovas();
            } catch (RuntimeException e) {
                log.warn("Avisos de notícias falharam: {}", e.getClass().getSimpleName());
            }
            log.info("Notícias: busca terminou, {} de {} fontes ok.", ok, total);
            return true;
        } finally {
            rodando.set(false);
        }
    }

    /** "Atualizar agora": começa em segundo plano. Devolve o motivo da recusa, ou null se iniciou. */
    public String pedirAgora(boolean admin) {
        if (rodando.get()) return "Já existe uma busca em andamento.";
        Instant agora = Instant.now();
        Instant anterior = ultimoPedido.get();
        if (!admin && Duration.between(anterior, agora).compareTo(INTERVALO_MANUAL) < 0) {
            return "Aguarde alguns minutos para atualizar de novo.";
        }
        ultimoPedido.set(agora);
        executor.execute(this::executar);
        return null;
    }

    /** Todo minuto: se já passou o horário de hoje e ainda não houve busca depois dele, busca (também recupera um servidor desligado às 06:00). */
    @Scheduled(fixedDelay = 60_000, initialDelay = 90_000)
    void verificarHorario() {
        try {
            if (!config.ativa() || rodando.get()) return;
            ZonedDateTime agora = ZonedDateTime.now(NoticiasConfig.FUSO);
            ZonedDateTime hoje = agora.toLocalDate().atTime(config.hora()).atZone(NoticiasConfig.FUSO);
            if (agora.isBefore(hoje)) return;
            Instant ultima = config.ultimaBusca().orElse(Instant.EPOCH);
            if (ultima.isBefore(hoje.toInstant())) executor.execute(this::executar);
        } catch (RuntimeException e) {
            log.warn("Verificação da busca de notícias falhou: {}", e.getClass().getSimpleName());
        }
    }
}
