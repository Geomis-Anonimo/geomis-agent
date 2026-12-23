package com.geomis.notify;

import com.geomis.common.BusinessException;
import com.geomis.settings.SettingsService;
import com.geomis.tools.CredentialCipher;
import com.geomis.tools.MiniJson;
import com.geomis.whatsapp.AgentMessenger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

/**
 * Único ponto de aviso ao dono. Cada evento vai para os canais ligados na tela de Notificações.
 * Envio assíncrono: quem avisa (monitoramento, lembrete, aprovação) não espera o Discord ou o push.
 */
@Service
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    public enum Event { LEMBRETE, ALERTA, APROVACAO, EVOLUCAO, METRICAS, NOTICIAS }
    public enum Channel { DISCORD, WHATSAPP, PUSH }

    public record Notice(Event event, String title, String body, String url) {}

    /** Resultado de um envio (usado pelo lembrete para saber se tenta de novo). */
    public record Delivery(int attempted, int delivered) {
        public boolean anyDelivered() { return attempted == 0 || delivered > 0; }
    }

    static final String DISCORD_KEY = "notify_discord_webhook_enc";
    static final String VAPID_KEY = "notify_vapid_enc";

    private final NotificationRuleRepository rules;
    private final PushSubscriptionRepository subscriptions;
    private final SettingsService settings;
    private final CredentialCipher cipher;
    private final AgentMessenger messenger;
    private final CaixaNotificacoes caixa;
    private final Executor executor;
    private final String vapidSubject;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public NotificationService(NotificationRuleRepository rules, PushSubscriptionRepository subscriptions,
                               SettingsService settings, CredentialCipher cipher, AgentMessenger messenger,
                               @Qualifier("webhookExecutor") Executor executor,
                               com.geomis.config.GeomisProperties props, CaixaNotificacoes caixa) {
        this.caixa = caixa;
        this.rules = rules;
        this.subscriptions = subscriptions;
        this.settings = settings;
        this.cipher = cipher;
        this.messenger = messenger;
        this.executor = executor;
        String first = props.allowedEmailSet().stream().sorted().findFirst().orElse("dono@localhost");
        this.vapidSubject = "mailto:" + first;
    }

    /** Dispara em segundo plano. */
    public void notifyAsync(Notice n) {
        executor.execute(() -> {
            try {
                send(n);
            } catch (Exception e) {
                log.warn("Falha ao notificar {}: {}", n.event(), e.getClass().getSimpleName());
            }
        });
    }

    /** Envia agora em todos os canais ligados para o evento. */
    public Delivery send(Notice n) {
        int attempted = 0;
        int delivered = 0;
        for (Channel ch : enabledChannels(n.event())) {
            boolean configured = switch (ch) {
                case DISCORD -> discordUrl().isPresent();
                case WHATSAPP -> settings.agentGroupJid().isPresent();
                case PUSH -> subscriptions.count() > 0;
            };
            if (!configured) continue;
            attempted++;
            if (sendTo(ch, n)) delivered++;
        }
        return new Delivery(attempted, delivered);
    }

    public boolean sendTo(Channel ch, Notice n) {
        try {
            return switch (ch) {
                case WHATSAPP -> {
                    messenger.toAgentGroup(n.body().startsWith(n.title()) ? n.body() : n.title() + "\n" + n.body());
                    yield true;
                }
                case DISCORD -> sendDiscord("**" + n.title() + "**\n" + n.body());
                case PUSH -> sendPushGuardando(n);
            };
        } catch (Exception e) {
            log.warn("Canal {} falhou: {}", ch, e.getClass().getSimpleName());
            return false;
        }
    }

    // ---------- configuração ----------

    /** Padrão de quem ainda não mexeu na tela (o mesmo da V5): lembrete em tudo; alerta e aprovação sem Discord; evolução só push. */
    static boolean defaultEnabled(Event e, Channel c) {
        if (e == Event.EVOLUCAO || e == Event.METRICAS) return c == Channel.PUSH;
        if (e == Event.NOTICIAS) return c == Channel.WHATSAPP; // avisos de palavra-chave (REGRAS.md 23.5): WhatsApp por padrão
        return e == Event.LEMBRETE || c != Channel.DISCORD;
    }

    /** As regras do usuário atual: as gravadas e, para o que falta, o padrão. */
    @Transactional(readOnly = true)
    public List<NotificationRule> rules() {
        Map<String, NotificationRule> stored = new HashMap<>();
        for (NotificationRule r : rules.findAllByOrderByEventAscChannelAsc()) stored.put(r.getEvent() + ":" + r.getChannel(), r);
        List<NotificationRule> out = new ArrayList<>();
        for (Event e : Event.values()) {
            for (Channel c : Channel.values()) {
                NotificationRule r = stored.get(e.name() + ":" + c.name());
                out.add(r != null ? r : new NotificationRule(e.name(), c.name(), defaultEnabled(e, c)));
            }
        }
        return out;
    }

    private List<Channel> enabledChannels(Event e) {
        return rules().stream().filter(r -> r.getEvent().equals(e.name()) && r.isEnabled())
                .map(r -> Channel.valueOf(r.getChannel())).toList();
    }

    @Transactional
    public void setRule(String event, String channel, boolean enabled) {
        Event.valueOf(event);
        Channel.valueOf(channel);
        NotificationRule r = rules.findByEventAndChannel(event, channel)
                .orElseGet(() -> new NotificationRule(event, channel, enabled));
        r.setEnabled(enabled);
        rules.save(r);
    }

    public Optional<String> discordHint() {
        return discordUrl().map(u -> "…/" + u.substring(Math.max(0, u.length() - 4)));
    }

    @Transactional
    public void setDiscord(String url) {
        if (url == null || url.isBlank()) {
            settings.set(DISCORD_KEY, "");
            return;
        }
        if (!DiscordWebhooks.valid(url)) {
            throw new BusinessException("URL de webhook do Discord inválida (https://discord.com/api/webhooks/...).");
        }
        settings.set(DISCORD_KEY, cipher.encrypt(url.trim(), DISCORD_KEY));
    }

    private Optional<String> discordUrl() {
        Optional<String> stored = settings.get(DISCORD_KEY);
        if (stored.isEmpty()) return Optional.empty();
        try {
            return Optional.of(cipher.decrypt(stored.get(), DISCORD_KEY));
        } catch (IllegalStateException e) {
            return Optional.empty();
        }
    }

    // ---------- push ----------

    @Transactional
    public synchronized WebPushCrypto.VapidKeys vapid() {
        Optional<String> stored = settings.get(VAPID_KEY);
        if (stored.isPresent()) {
            Map<String, Object> m = MiniJson.parseObject(cipher.decrypt(stored.get(), VAPID_KEY));
            return new WebPushCrypto.VapidKeys((String) m.get("pub"), (String) m.get("priv"));
        }
        WebPushCrypto.VapidKeys k = WebPushCrypto.generateVapid();
        settings.set(VAPID_KEY, cipher.encrypt(MiniJson.stringify(Map.of("pub", k.publicKey(), "priv", k.privateKey())), VAPID_KEY));
        return k;
    }

    @Transactional
    public void subscribe(String endpoint, String p256dh, String auth, String label) {
        if (!PushHosts.allowed(endpoint) || endpoint.length() > 1000) {
            throw new BusinessException("Serviço de push não reconhecido.");
        }
        try {
            if (WebPushCrypto.decode(p256dh).length != 65 || WebPushCrypto.decode(auth).length != 16) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Chaves de push inválidas.");
        }
        if (subscriptions.count() >= 20) throw new BusinessException("Limite de 20 aparelhos com push.");
        PushSubscription existing = subscriptions.findByEndpoint(endpoint).orElse(null);
        if (existing != null) subscriptions.delete(existing);
        subscriptions.save(new PushSubscription(endpoint, p256dh, auth,
                label == null ? null : label.substring(0, Math.min(label.length(), 120))));
    }

    @Transactional
    public void unsubscribe(String endpoint) {
        subscriptions.findByEndpoint(endpoint).ifPresent(subscriptions::delete);
    }

    public List<PushSubscription> devices() {
        return subscriptions.findAll();
    }

    @Transactional
    public void removeDevice(long id) {
        subscriptions.deleteById(id);
    }

    /**
     * Guarda no sininho antes de enviar (o painel já acha o aviso quando o push chega) e desfaz se nenhum
     * aparelho confirmou: assim as novas tentativas de um lembrete não repetem o item. Falha no sininho
     * nunca impede o push.
     */
    private boolean sendPushGuardando(Notice n) throws Exception {
        Optional<Long> guardado = Optional.empty();
        try {
            guardado = caixa.guardar(n.event().name(), n.title(), n.body(), n.url());
        } catch (Exception e) {
            log.warn("Sininho não gravou: {}", e.getClass().getSimpleName());
        }
        boolean entregue = false;
        try {
            entregue = sendPushAll(n) > 0;
        } finally {
            if (!entregue) guardado.ifPresent(caixa::remover);
        }
        return entregue;
    }

    int sendPushAll(Notice n) throws Exception {
        WebPushCrypto.VapidKeys keys = vapid();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", n.title());
        payload.put("body", n.body().length() > 1500 ? n.body().substring(0, 1500) + "…" : n.body());
        payload.put("url", n.url() == null ? "/" : n.url());
        byte[] json = MiniJson.stringify(payload).getBytes(StandardCharsets.UTF_8);
        int ok = 0;
        for (PushSubscription s : subscriptions.findAll()) {
            if (!PushHosts.allowed(s.getEndpoint())) continue;
            byte[] body = WebPushCrypto.encrypt(json, s.getP256dh(), s.getAuth());
            HttpRequest req = HttpRequest.newBuilder(URI.create(s.getEndpoint()))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/octet-stream")
                    .header("Content-Encoding", "aes128gcm")
                    .header("TTL", "86400")
                    .header("Urgency", "high")
                    .header("Authorization", WebPushCrypto.vapidAuthorization(s.getEndpoint(), vapidSubject, keys,
                            Instant.now().getEpochSecond()))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (res.statusCode() == 404 || res.statusCode() == 410) {
                subscriptions.delete(s); // aparelho desinscrito
            } else if (res.statusCode() >= 200 && res.statusCode() < 300) {
                ok++;
            }
        }
        return ok;
    }

    boolean sendDiscord(String text) throws Exception {
        String url = discordUrl().orElse(null);
        if (url == null || !DiscordWebhooks.valid(url)) return false;
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MiniJson.stringify(
                        Map.of("content", DiscordWebhooks.fit(text), "allowed_mentions", Map.of("parse", List.of())))))
                .build();
        int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
        return status >= 200 && status < 300;
    }
}
