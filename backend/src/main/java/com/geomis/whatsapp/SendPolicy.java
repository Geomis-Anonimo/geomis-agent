package com.geomis.whatsapp;

import com.geomis.common.BusinessException;

import com.geomis.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Onde o agente pode escrever no WhatsApp (REGRAS.md, seções 4.1 e 4.2):
 * - no grupo do agente, desde que só o dono participe dele;
 * - numa conversa que o dono liberou em Configurações → Agente no WhatsApp (padrão: só leitura).
 * Em qualquer outra conversa o envio é bloqueado, mesmo que algum código peça.
 */
@Component
public class SendPolicy {
    private static final Logger log = LoggerFactory.getLogger(SendPolicy.class);
    private static final Duration CACHE = Duration.ofMinutes(5);

    private record Size(Integer value, Instant at) {}

    private final SettingsService settings;
    private final WriteTargetRepository targets;
    private final EvolutionClient evolution;
    private final Map<String, Size> sizes = new ConcurrentHashMap<>();

    public SendPolicy(SettingsService settings, WriteTargetRepository targets, EvolutionClient evolution) {
        this.settings = settings;
        this.targets = targets;
        this.evolution = evolution;
    }

    public boolean canSend(String jid) {
        if (jid == null) return false;
        if (isAgentGroup(jid)) return agentGroupIsPrivate(jid);
        return targets.existsByChatJid(jid);
    }

    public boolean isAgentGroup(String jid) {
        return settings.agentGroupJid().map(jid::equals).orElse(false);
    }

    /** O grupo do agente atual tem outras pessoas? Nesse caso o agente não lê nem responde nele. */
    public boolean agentGroupIsShared() {
        Optional<String> jid = settings.agentGroupJid();
        return jid.isPresent() && !agentGroupIsPrivate(jid.get());
    }

    boolean agentGroupIsPrivate(String jid) {
        Integer size = size(jid);
        boolean ok = size == null || size <= 1; // sem informação da Evolution: não bloqueia
        if (!ok) log.warn("Grupo do agente tem {} participantes: o agente não lê nem escreve nele.", size);
        return ok;
    }

    /** Recusa um grupo com outras pessoas como grupo do agente. */
    public void requirePrivateGroup(String jid) {
        sizes.remove(jid);
        Integer size = size(jid);
        if (size != null && size > 1) {
            throw new BusinessException("Esse grupo tem " + size + " participantes. O grupo do agente precisa ter só você: "
                    + "crie um grupo novo só com você e defina ele.");
        }
    }

    /** Depois de trocar o grupo do agente, esquece o que sabia (o próximo envio confere de novo). */
    public void forget() {
        sizes.clear();
    }

    private Integer size(String jid) {
        Size cached = sizes.get(jid);
        if (cached != null && cached.at().isAfter(Instant.now().minus(CACHE))) return cached.value();
        try {
            Integer value = evolution.fetchGroups().stream().filter(g -> g.jid().equals(jid))
                    .map(EvolutionClient.Group::size).findFirst().orElse(null);
            sizes.put(jid, new Size(value, Instant.now()));
            return value;
        } catch (Exception e) {
            log.warn("Não consegui conferir os participantes do grupo: {}", e.getClass().getSimpleName());
            return cached == null ? null : cached.value();
        }
    }
}
