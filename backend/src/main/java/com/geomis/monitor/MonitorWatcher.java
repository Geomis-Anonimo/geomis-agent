package com.geomis.monitor;

import com.geomis.common.Text;
import com.geomis.config.GeomisProperties;
import com.geomis.notify.NotificationService;
import com.geomis.whatsapp.IncomingMessage;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Verifica mensagens de conversas monitoradas. Filtro 100% determinístico: não usa IA. */
@Component
public class MonitorWatcher {

    private final MonitorRuleRepository rules;
    private final MonitorAlertRepository alerts;
    private final NotificationService notifications;
    private final String ownerDigits;

    public MonitorWatcher(MonitorRuleRepository rules, MonitorAlertRepository alerts,
                          NotificationService notifications, GeomisProperties props) {
        this.rules = rules;
        this.alerts = alerts;
        this.notifications = notifications;
        this.ownerDigits = props.ownerNumber() == null ? "" : props.ownerNumber().replaceAll("\\D", "");
    }

    public void check(IncomingMessage msg) {
        if (msg.fromMe()) return; // o que eu mesmo escrevo não gera alerta

        Optional<MonitorRule> rule = rules.findFirstByChatJidAndActiveTrue(msg.chatJid());
        if (rule.isEmpty() && msg.chatJidAlt() != null) {
            rule = rules.findFirstByChatJidAndActiveTrue(msg.chatJidAlt());
        }
        if (rule.isEmpty()) return;

        MonitorRule r = rule.get();
        String reason = null;
        if (r.isNotifyMention() && mentionsOwner(msg)) {
            reason = "mencionou você";
        } else {
            Optional<String> kw = KeywordMatcher.firstMatch(msg.text(), r.getKeywords());
            if (kw.isPresent()) reason = "palavra-chave \"" + kw.get() + "\"";
        }
        if (reason == null) return;

        String excerpt = Text.truncate(msg.text(), 300);
        alerts.save(new MonitorAlert(r, msg.senderName(), excerpt, reason));
        String title = "🔔 #" + r.getId() + " · " + r.getChatName();
        notifications.notifyAsync(new NotificationService.Notice(NotificationService.Event.ALERTA, title,
                title + "\nDe: " + msg.senderName() + "\nMotivo: " + reason + "\n\n\"" + excerpt + "\"", "/whatsapp"));
    }

    boolean mentionsOwner(IncomingMessage msg) {
        if (ownerDigits.isEmpty()) return false;
        boolean tagged = msg.mentionedJids().stream().anyMatch(j -> j.startsWith(ownerDigits + "@"));
        return tagged || msg.text().contains("@" + ownerDigits);
    }
}
