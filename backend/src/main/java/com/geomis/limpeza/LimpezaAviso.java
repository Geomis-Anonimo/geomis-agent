package com.geomis.limpeza;

import com.geomis.config.GeomisProperties;
import com.geomis.notify.NotificationService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/** Falha da limpeza avisa o admin pelo evento Métricas. Vai só o nome do que falhou. */
@Component
public class LimpezaAviso {
    private static final Logger log = LoggerFactory.getLogger(LimpezaAviso.class);

    private final NotificationService avisos;
    private final GeomisProperties props;

    public LimpezaAviso(NotificationService avisos, GeomisProperties props) {
        this.avisos = avisos;
        this.props = props;
    }

    public void falhou(List<String> itens) {
        for (String admin : props.allowedEmailSet()) {
            try {
                Atual.como(admin, () -> avisos.notifyAsync(new NotificationService.Notice(NotificationService.Event.METRICAS,
                        "🧹 Limpeza do banco com falha", "Falhou em: " + String.join(", ", itens) + ". Veja em Métricas → Ajustes.", "/metricas")));
            } catch (RuntimeException e) {
                log.warn("Não consegui avisar sobre a falha da limpeza: {}", e.getClass().getSimpleName());
            }
        }
    }
}
