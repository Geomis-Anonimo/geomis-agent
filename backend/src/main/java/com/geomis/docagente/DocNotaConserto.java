package com.geomis.docagente;

import com.geomis.docs.AreaAgente;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Ao subir, junta os parágrafos repetidos do README do módulo Métricas. A nota é gravada na aprovação, pelo código que
 * ainda está no ar; por isso o conserto roda na subida seguinte. Sem repetição, não faz nada.
 */
@Component
class DocNotaConserto {
    private static final Logger log = LoggerFactory.getLogger(DocNotaConserto.class);
    static final String README = AreaAgente.PROJETOS + "/metricas/README.md";

    private final DocService docs;
    private final DocNodeRepository nodes;

    DocNotaConserto(DocService docs, DocNodeRepository nodes) {
        this.docs = docs;
        this.nodes = nodes;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void consertar() {
        try {
            for (String owner : Atual.sistema(nodes::owners)) {
                Atual.como(owner, () -> nodes.findByPath(README).ifPresent(n -> {
                    String antes = n.getContent();
                    if (antes == null) return;
                    String depois = DocNotaMesclar.semParagrafosRepetidos(antes);
                    if (!depois.equals(antes)) docs.writeAgente(README, depois);
                }));
            }
        } catch (RuntimeException e) {
            log.warn("Não consegui conferir o README de Métricas: {}", e.getClass().getSimpleName());
        }
    }
}
