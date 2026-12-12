package com.geomis.whatsapp;

import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Grupos do WhatsApp conectado, lidos do banco do Geomis (tabela whatsapp_group).
 * A Evolution é só o transporte: ela avisa as mudanças pelo webhook e o Geomis guarda.
 *
 * - Leitura (telas, regra de envio, monitoramentos, comandos): só do banco, sem esperar a Evolution.
 * - Eventos de grupo do webhook: atualizam o grupo afetado.
 * - Sincronização completa: ao subir, ao conectar o WhatsApp e uma vez por dia (cobre evento perdido).
 */
@Service
public class GroupDirectory {
    private static final Logger log = LoggerFactory.getLogger(GroupDirectory.class);

    private final WhatsAppGroupRepository repo;
    private final EvolutionClient evolution;
    private final TransactionTemplate tx;
    private final Executor executor;
    /** Usuários com sincronização em andamento (uma por vez, por usuário). */
    private final Set<String> syncing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Instancias instancias;

    public GroupDirectory(WhatsAppGroupRepository repo, EvolutionClient evolution, TransactionTemplate tx,
                          @Qualifier("webhookExecutor") Executor executor, Instancias instancias) {
        this.instancias = instancias;
        this.repo = repo;
        this.evolution = evolution;
        this.tx = tx;
        this.executor = executor;
    }

    /** Todos os grupos, por nome. Banco vazio (primeira vez): sincroniza antes de responder. */
    public List<EvolutionClient.Group> list() {
        List<WhatsAppGroup> all = repo.findAllByOrderByNameAsc();
        if (all.isEmpty() && syncAll()) all = repo.findAllByOrderByNameAsc();
        return all.stream().map(WhatsAppGroup::toGroup).toList();
    }

    public Optional<EvolutionClient.Group> find(String jid) {
        return jid == null ? Optional.empty() : repo.findByJid(jid).map(WhatsAppGroup::toGroup);
    }

    /**
     * Consulta o grupo ao vivo na Evolution e atualiza o banco. Para checagens de segurança
     * (ex.: definir o grupo do agente). Se a consulta de um grupo só falhar, sincroniza tudo.
     */
    public Optional<EvolutionClient.Group> refresh(String jid) {
        try {
            Optional<EvolutionClient.Group> g = evolution.fetchGroup(jid);
            if (g.isPresent()) {
                save(List.of(g.get()));
                return find(jid);
            }
        } catch (Exception e) {
            log.warn("Consulta do grupo falhou ({}); sincronizando todos", e.getClass().getSimpleName());
            syncAll();
        }
        return find(jid);
    }

    /** Evento de grupo do webhook: atualiza os grupos citados, fora da thread do webhook. */
    public void onGroupEvent(Collection<String> jids) {
        if (jids.isEmpty()) return;
        background(() -> {
            for (String jid : new LinkedHashSet<>(jids)) {
                try {
                    refresh(jid);
                } catch (Exception e) {
                    log.warn("Não consegui atualizar um grupo: {}", e.getClass().getSimpleName());
                }
            }
        });
    }

    /** WhatsApp conectou: sincroniza tudo em segundo plano. */
    public void onConnected() {
        background(this::syncAll);
    }

    /** Fila cheia não derruba o webhook: a sincronização diária cobre o que ficar para trás. */
    private void background(Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            log.warn("Fila ocupada: atualização de grupos adiada para a próxima sincronização");
        }
    }

    /**
     * Busca todos os grupos na Evolution e espelha no banco (inclui, atualiza e tira os que saíram).
     * Uma sincronização por vez. Devolve false se não deu (WhatsApp desconectado, Evolution fora do ar).
     */
    public boolean syncAll() {
        String owner = Atual.email();
        if (!syncing.add(owner)) return false;
        try {
            List<EvolutionClient.Group> groups = evolution.fetchGroups();
            tx.executeWithoutResult(s -> {
                Set<String> seen = new HashSet<>();
                for (EvolutionClient.Group g : groups) seen.add(g.jid());
                save(groups);
                repo.findAll().stream().filter(x -> !seen.contains(x.getJid())).forEach(repo::delete);
            });
            log.info("Grupos do WhatsApp sincronizados: {}", groups.size());
            return true;
        } catch (Exception e) {
            log.warn("Sincronização de grupos não feita: {}", e.getClass().getSimpleName());
            return false;
        } finally {
            syncing.remove(owner);
        }
    }

    private void save(List<EvolutionClient.Group> groups) {
        tx.executeWithoutResult(s -> {
            for (EvolutionClient.Group g : groups) {
                WhatsAppGroup row = repo.findByJid(g.jid()).orElseGet(() -> new WhatsAppGroup(g.jid()));
                row.update(g.name(), g.size());
                repo.save(row);
            }
        });
    }

    /** Ao subir: garante os eventos de grupo no webhook da instância e sincroniza. Não trava a subida. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        // cada instância (a principal e a de cada usuário) roda como o dono dela
        Atual.sistema(instancias::todas).forEach((owner, instance) -> Atual.como(owner, () -> background(() -> {
            try {
                String state = evolution.connectionState(instance);
                if ("not_created".equals(state) || "unavailable".equals(state)) return;
                evolution.configureWebhook(instance);
                if ("open".equals(state)) syncAll();
            } catch (Exception e) {
                log.warn("Preparação dos grupos na subida não feita: {}", e.getClass().getSimpleName());
            }
        })));
    }

    /** Conferência diária, para o caso de algum evento ter se perdido. */
    @Scheduled(cron = "0 40 4 * * *", zone = "America/Sao_Paulo")
    public void daily() {
        Atual.sistema(instancias::todas).forEach((owner, instance) -> Atual.como(owner, () -> {
            if ("open".equals(evolution.connectionState(instance))) syncAll();
        }));
    }
}
