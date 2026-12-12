package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.common.Json;
import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Cliente da Evolution API v2 (gateway do WhatsApp). */
@Component
public class EvolutionClient {
    private static final Logger log = LoggerFactory.getLogger(EvolutionClient.class);

    /** size = número de participantes (null se a Evolution não informar). */
    public record Group(String jid, String name, Integer size) {}
    public record QrCode(String base64, String pairingCode) {}

    private final RestClient http;
    private final GeomisProperties.Evolution cfg;

    public EvolutionClient(GeomisProperties props) {
        this.cfg = props.evolution();
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(5));
        rf.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder()
                .baseUrl(cfg.url())
                .requestFactory(rf)
                .defaultHeader("apikey", cfg.apiKey())
                .build();
    }

    /** Estado da conexão: "open", "connecting", "close", "not_created" ou "unavailable". */
    public String connectionState() {
        try {
            Object res = http.get().uri("/instance/connectionState/{i}", cfg.instance())
                    .retrieve().body(Object.class);
            String state = Json.str(res, "instance", "state");
            return state == null ? "unknown" : state;
        } catch (HttpClientErrorException.NotFound e) {
            return "not_created";
        } catch (RestClientException e) {
            log.warn("Evolution indisponível: {}", e.getMessage());
            return "unavailable";
        }
    }

    /** Garante que a instância existe e que o webhook aponta para o backend. */
    public void ensureInstance() {
        if ("not_created".equals(connectionState())) {
            http.post().uri("/instance/create")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "instanceName", cfg.instance(),
                            "integration", "WHATSAPP-BAILEYS",
                            "qrcode", true))
                    .retrieve().toBodilessEntity();
        }
        String url = cfg.webhookBaseUrl() + "/webhook/evolution/" + cfg.webhookSecret();
        http.post().uri("/webhook/set/{i}", cfg.instance())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("webhook", Map.of(
                        "enabled", true,
                        "url", url,
                        "webhookByEvents", false,
                        "webhookBase64", false,
                        "events", List.of("MESSAGES_UPSERT", "CONNECTION_UPDATE"))))
                .retrieve().toBodilessEntity();
    }

    public QrCode connect() {
        ensureInstance();
        Object res = http.get().uri("/instance/connect/{i}", cfg.instance())
                .retrieve().body(Object.class);
        if (res == null) throw new BusinessException(HttpStatus.BAD_GATEWAY, "Evolution não retornou QR Code");
        return new QrCode(Json.str(res, "base64"), Json.str(res, "pairingCode"));
    }

    public void logout() {
        try {
            http.delete().uri("/instance/logout/{i}", cfg.instance()).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException e) {
            log.info("Logout ignorado: {}", e.getStatusCode());
        }
    }

    public List<Group> fetchGroups() {
        Object res = http.get()
                .uri(b -> b.path("/group/fetchAllGroups/{i}").queryParam("getParticipants", "false").build(cfg.instance()))
                .retrieve().body(Object.class);
        List<Group> out = new ArrayList<>();
        if (res instanceof List<?> groups) {
            for (Object g : groups) {
                String jid = Json.str(g, "id");
                if (jid == null) continue;
                String name = Json.str(g, "subject");
                Integer size = Json.at(g, "size") instanceof Number n ? n.intValue() : null;
                out.add(new Group(jid, name == null || name.isBlank() ? "(sem nome)" : name, size));
            }
        }
        return out;
    }

    /** Envia texto e devolve o ID da mensagem criada (para o anti-loop). */
    public String sendText(String jid, String text) {
        Object res = http.post().uri("/message/sendText/{i}", cfg.instance())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("number", jid, "text", text))
                .retrieve().body(Object.class);
        return Json.str(res, "key", "id");
    }
}
