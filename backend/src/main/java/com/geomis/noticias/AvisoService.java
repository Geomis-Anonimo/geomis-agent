package com.geomis.noticias;

import com.geomis.config.GeomisProperties;
import com.geomis.noticias.AvisoMensagem.Acerto;
import com.geomis.noticias.NoticiaStore.Item;
import com.geomis.noticias.PalavraMatcher.Palavra;
import com.geomis.notify.NotificationService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Avisos por palavra-chave (REGRAS.md 23.5). Sai pelos canais do evento "Notícias" em Configurações → Notificações
 * (nenhum canal novo). As palavras são gerais (do admin): o aviso vai para cada admin, pelos canais dele.
 */
@Service
public class AvisoService {
    private static final Logger log = LoggerFactory.getLogger(AvisoService.class);
    /** Só entram no aviso notícias coletadas nas últimas 48 h e publicadas nos últimos 3 dias (nada de aviso "velho"). */
    static final Duration JANELA_COLETA = Duration.ofHours(48);
    static final Duration JANELA_PUBLICACAO = Duration.ofDays(3);

    /** Envio a um admin. Devolve true se entregou (ou se ele não tem canal configurado, para não repetir para sempre). */
    public interface Envio {
        boolean enviar(String admin, AvisoMensagem.Mensagem m);
    }

    private final NoticiaStore store;
    private final NoticiasConfig config;
    private final Envio envio;
    private final java.util.Set<String> admins;

    @org.springframework.beans.factory.annotation.Autowired
    public AvisoService(NoticiaStore store, NoticiasConfig config, NotificationService notify, GeomisProperties props) {
        this(store, config, (admin, m) -> Atual.como(admin, () ->
                notify.send(new NotificationService.Notice(NotificationService.Event.NOTICIAS, m.titulo(), m.corpo(), "/noticias")).anyDelivered()),
                props.allowedEmailSet());
    }

    AvisoService(NoticiaStore store, NoticiasConfig config, Envio envio, java.util.Set<String> admins) {
        this.store = store;
        this.config = config;
        this.envio = envio;
        this.admins = admins;
    }

    /** Acertos de cada notícia candidata contra as palavras ativas (pura: sem envio). */
    static List<Acerto> acertos(List<Item> candidatas, List<Palavra> palavras) {
        List<Acerto> out = new ArrayList<>();
        for (Item n : candidatas) {
            List<Palavra> casadas = PalavraMatcher.casadas(n.titulo(), n.resumo(), n.categoriaId(), palavras);
            if (!casadas.isEmpty()) out.add(new Acerto(n.id(), n.titulo(), n.fonte(), casadas.stream().map(Palavra::texto).toList()));
        }
        return out;
    }

    /** Avisa o que bateu e ainda não foi avisado. Sem resultado, não envia nada. Devolve quantas notícias foram avisadas. */
    public int avisarNovas() {
        List<Palavra> palavras = store.palavrasAtivas();
        if (palavras.isEmpty()) return 0;
        Instant agora = Instant.now();
        List<Acerto> acertos = acertos(store.candidatasAoAviso(agora.minus(JANELA_COLETA), agora.minus(JANELA_PUBLICACAO)), palavras);
        if (acertos.isEmpty()) return 0;
        List<AvisoMensagem.Mensagem> mensagens = AvisoMensagem.montar(config.modoAviso(), acertos);
        boolean entregue = admins.isEmpty(); // sem admin configurado não há para quem avisar: não fica reenviando
        for (String admin : admins) {
            boolean todas = true;
            for (AvisoMensagem.Mensagem m : mensagens) {
                try {
                    todas &= envio.enviar(admin, m);
                } catch (RuntimeException e) {
                    log.warn("Aviso de notícias não saiu: {}", e.getClass().getSimpleName());
                    todas = false;
                }
            }
            entregue |= todas;
        }
        if (!entregue) return 0; // nenhum admin recebeu: mantém para tentar na próxima busca
        for (Acerto a : acertos) store.marcarAvisada(a.noticiaId(), a.palavras(), agora);
        return acertos.size();
    }

    /** Prévia do que sairia hoje: notícias dos últimos 3 dias que batem com as palavras (sem enviar e sem marcar). Sem acerto, um exemplo. */
    public List<AvisoMensagem.Mensagem> previa() {
        Instant agora = Instant.now();
        List<Palavra> palavras = store.palavrasAtivas();
        List<Item> recentes = store.listar("-", NoticiaStore.Filtro.todas().comDesde(agora.minus(JANELA_PUBLICACAO)), 500);
        List<Acerto> acertos = acertos(recentes, palavras);
        if (acertos.isEmpty()) {
            acertos = List.of(new Acerto(0, "Exemplo de título de uma notícia", "Fonte", List.of(palavras.isEmpty() ? "palavra" : palavras.get(0).texto())));
        }
        return AvisoMensagem.montar(config.modoAviso(), acertos);
    }
}
