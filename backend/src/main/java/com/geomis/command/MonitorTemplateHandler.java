package com.geomis.command;

import com.geomis.common.BusinessException;
import com.geomis.monitor.MonitorRule;
import com.geomis.monitor.MonitorRuleService;
import com.geomis.monitor.MonitorTemplate;
import org.springframework.stereotype.Component;

@Component
public class MonitorTemplateHandler implements TemplateHandler {
    private final MonitorRuleService service;

    public MonitorTemplateHandler(MonitorRuleService service) {
        this.service = service;
    }

    public boolean matches(String text) {
        return MonitorTemplate.looksLikeTemplate(text);
    }

    public String handle(String text) {
        MonitorTemplate.Result parsed = MonitorTemplate.parse(text);
        if (!parsed.ok()) {
            return "⚠️ Não consegui salvar:\n• " + String.join("\n• ", parsed.errors())
                    + "\n\nModelo:\n" + MonitorTemplate.BLANK;
        }
        try {
            MonitorRule r = service.create(parsed.input());
            String kws = r.getKeywords().isEmpty() ? "(nenhuma)" : String.join(", ", r.getKeywords());
            return "✅ Monitoramento #" + r.getId() + " salvo\n"
                    + (r.isGroup() ? "Grupo: " : "Contato: ") + r.getChatName()
                    + "\nPalavras-chave: " + kws
                    + "\nAvisar menções: " + (r.isNotifyMention() ? "sim" : "não");
        } catch (BusinessException e) {
            return "⚠️ " + e.getMessage();
        }
    }
}
