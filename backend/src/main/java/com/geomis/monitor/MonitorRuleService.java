package com.geomis.monitor;

import com.geomis.common.BusinessException;
import com.geomis.common.Text;
import com.geomis.whatsapp.EvolutionClient;
import com.geomis.whatsapp.GroupDirectory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class MonitorRuleService {

    private final MonitorRuleRepository rules;
    private final MonitorAlertRepository alerts;
    private final GroupDirectory groups;

    public MonitorRuleService(MonitorRuleRepository rules, MonitorAlertRepository alerts, GroupDirectory groups) {
        this.rules = rules;
        this.alerts = alerts;
        this.groups = groups;
    }

    @Transactional
    public MonitorRule create(MonitorRuleInput in) {
        String jid;
        String name;
        if (in.isGroup()) {
            EvolutionClient.Group g = resolveGroup(in.target());
            jid = g.jid();
            name = g.name();
        } else {
            if (!MonitorTemplate.isPhone(in.target()))
                throw new BusinessException("Número inválido. Use DDI e DDD, só dígitos. Ex.: 5511999999999");
            String digits = MonitorTemplate.digits(in.target());
            jid = digits + "@s.whatsapp.net";
            name = "+" + digits;
        }

        rules.findFirstByChatJidAndActiveTrue(jid).ifPresent(existing -> {
            throw new BusinessException(HttpStatus.CONFLICT,
                    "Já existe o monitoramento #" + existing.getId() + " para \"" + existing.getChatName()
                            + "\". Remova antes com /remover-monitoramento " + existing.getId());
        });

        List<String> keywords = in.keywords().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (keywords.isEmpty() && !in.notifyMention())
            throw new BusinessException("Informe ao menos uma palavra-chave ou ative o aviso de menção.");

        return rules.save(new MonitorRule(jid, name, in.isGroup(), keywords, in.notifyMention()));
    }

    public List<MonitorRule> listActive() {
        return rules.findByActiveTrueOrderByIdAsc();
    }

    @Transactional
    public MonitorRule remove(long id) {
        MonitorRule r = rules.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Monitoramento #" + id + " não existe."));
        r.deactivate();
        return r;
    }

    /**
     * Avisos recentes com a regra já carregada. Sem join fetch de propósito: o filtro por dono do Hibernate
     * (@TenantId) gera "owner" ambíguo quando junta duas tabelas com dono; a regra vem num select próprio.
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<MonitorAlert> recentAlerts(int limit) {
        List<MonitorAlert> list = alerts.findAllByOrderByCreatedAtDesc(PageRequest.of(0, Math.min(Math.max(limit, 1), 200)));
        list.forEach(a -> org.hibernate.Hibernate.initialize(a.getRule()));
        return list;
    }

    private EvolutionClient.Group resolveGroup(String nameQuery) {
        String q = Text.fold(nameQuery);
        List<EvolutionClient.Group> all = groups.list();
        // grupo novo que ainda não chegou pelo webhook: sincroniza uma vez e procura de novo
        if (all.stream().noneMatch(g -> Text.fold(g.name()).contains(q)) && groups.syncAll()) all = groups.list();

        List<EvolutionClient.Group> exact = all.stream().filter(g -> Text.fold(g.name()).equals(q)).toList();
        if (exact.size() == 1) return exact.get(0);

        List<EvolutionClient.Group> candidates = exact.isEmpty()
                ? all.stream().filter(g -> Text.fold(g.name()).contains(q)).toList()
                : exact;

        if (candidates.size() == 1) return candidates.get(0);
        if (candidates.isEmpty())
            throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrei nenhum grupo com o nome \"" + nameQuery + "\".");

        String options = candidates.stream().limit(10)
                .map(g -> "• " + g.name())
                .collect(Collectors.joining("\n"));
        throw new BusinessException(HttpStatus.CONFLICT,
                "Encontrei mais de um grupo para \"" + nameQuery + "\":\n" + options
                        + "\nReenvie o modelo com o nome exato.");
    }
}
