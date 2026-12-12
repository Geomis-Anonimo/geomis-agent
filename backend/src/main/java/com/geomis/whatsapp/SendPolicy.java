package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Onde o agente pode escrever no WhatsApp (REGRAS.md, seções 4.1 e 4.2):
 * - no grupo do agente, desde que só o dono participe dele;
 * - numa conversa que o dono liberou em WhatsApp → Escrita do agente (padrão: só leitura).
 * Em qualquer outra conversa o envio é bloqueado, mesmo que algum código peça.
 *
 * O número de participantes vem da tabela whatsapp_group (GroupDirectory), mantida pelo webhook:
 * conferir não espera a Evolution.
 */
@Component
public class SendPolicy {
    private static final Logger log = LoggerFactory.getLogger(SendPolicy.class);

    private final SettingsService settings;
    private final WriteTargetRepository targets;
    private final GroupDirectory groups;

    public SendPolicy(SettingsService settings, WriteTargetRepository targets, GroupDirectory groups) {
        this.settings = settings;
        this.targets = targets;
        this.groups = groups;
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
        Integer size = groups.find(jid).map(EvolutionClient.Group::size).orElse(null);
        boolean ok = size == null || size <= 1; // sem informação: não bloqueia
        if (!ok) log.warn("Grupo do agente tem {} participantes: o agente não lê nem escreve nele.", size);
        return ok;
    }

    /** Recusa um grupo com outras pessoas como grupo do agente (confere ao vivo na Evolution). */
    public void requirePrivateGroup(String jid) {
        Integer size = groups.refresh(jid).map(EvolutionClient.Group::size).orElse(null);
        if (size != null && size > 1) {
            throw new BusinessException("Esse grupo tem " + size + " participantes. O grupo do agente precisa ter só você: "
                    + "crie um grupo novo só com você e defina ele.");
        }
    }
}
