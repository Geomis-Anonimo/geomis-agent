package com.geomis.evolucao;

import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Confere o resultado das rodadas em andamento mesmo sem o painel aberto, para o aviso (push) chegar
 * quando o agente terminar (REGRAS.md 18.2). Só lê o GitHub; não muda nada fora do pedido.
 */
@Component
public class EvolucaoWatcher {
    private static final Logger log = LoggerFactory.getLogger(EvolucaoWatcher.class);
    private final EvolucaoService service;

    public EvolucaoWatcher(EvolucaoService service) {
        this.service = service;
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 60_000)
    public void conferir() {
        try {
            for (Pedido p : Atual.sistema(service::trabalhando)) {
                try {
                    Atual.como(p.getOwner(), () -> service.abrir(p.getId()));
                } catch (RuntimeException e) {
                    log.warn("Evolução {}: conferência falhou: {}", p.getId(), e.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Conferência das evoluções falhou: {}", e.getClass().getSimpleName());
        }
    }
}
