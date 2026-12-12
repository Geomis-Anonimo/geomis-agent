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

/**
 * Cliente da Evolution API v2 (gateway do WhatsApp). Sem instância explícita, age na instância do
 * usuário atual (cada usuário tem a sua: REGRAS.md 19.5).
 */
@Component
public class EvolutionClient {
    private static final Logger log = LoggerFactory.getLogger(EvolutionClient.class);

    /** size = número de participantes (null se a Evolution não informar). */
    public record Group(String jid, String name, Integer size) {}
    public record QrCode(String base64, String pairingCode) {}

    private final RestClient http;
    private final GeomisProperties.Evolution cfg;
    private final Instancias instancias;

    public EvolutionClient(GeomisProperties props, Instancias instancias) {
        this.cfg = props.evolution();
        this.instancias = instancias;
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
        return instancias.doAtual().map(this::connectionState).orElse("not_created");
    }

    public String connectionState(String instance) {
        try {
            Object res = http.get().uri("/instance/connectionState/{i}", instance)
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
    void ensureInstance(String instance) {
        if ("not_created".equals(connectionState(instance))) {
            http.post().uri("/instance/create")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "instanceName", instance,
                            "integration", "WHATSAPP-BAILEYS",
                            "qrcode", true))
                    .retrieve().toBodilessEntity();
        }
        configureWebhook(instance);
    }

    /** Eventos que o backend recebe: mensagens, conexão e mudanças de grupo (mantêm a tabela whatsapp_group). */
    static final List<String> WEBHOOK_EVENTS = List.of(
            "MESSAGES_UPSERT", "CONNECTION_UPDATE", "GROUPS_UPSERT", "GROUPS_UPDATE", "GROUP_PARTICIPANTS_UPDATE");

    /** Aponta o webhook da instância para o backend, com os eventos acima. */
    public void configureWebhook(String instance) {
        String url = cfg.webhookBaseUrl() + "/webhook/evolution/" + cfg.webhookSecret();
        http.post().uri("/webhook/set/{i}", instance)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("webhook", Map.of(
                        "enabled", true,
                        "url", url,
                        "webhookByEvents", false,
                        "webhookBase64", false,
                        "events", WEBHOOK_EVENTS)))
                .retrieve().toBodilessEntity();
    }

    /** Conecta o WhatsApp do usuário atual (cria a instância dele se preciso) e devolve o QR Code. */
    public QrCode connect() {
        String instance = instancias.garantirDoAtual();
        ensureInstance(instance);
        Object res = http.get().uri("/instance/connect/{i}", instance)
                .retrieve().body(Object.class);
        if (res == null) throw new BusinessException(HttpStatus.BAD_GATEWAY, "Evolution não retornou QR Code");
        return new QrCode(Json.str(res, "base64"), Json.str(res, "pairingCode"));
    }

    public void logout() {
        instancias.doAtual().ifPresent(this::logout);
    }

    public void logout(String instance) {
        try {
            http.delete().uri("/instance/logout/{i}", instance).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException e) {
            log.info("Logout ignorado: {}", e.getStatusCode());
        }
    }

    /** Apaga a instância na Evolution (usuário removido, ou WhatsApp para usuários desligado). Nunca a principal. */
    public void deleteInstance(String instance) {
        if (instance == null || instance.equals(cfg.instance())) return;
        logout(instance);
        try {
            http.delete().uri("/instance/delete/{i}", instance).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException e) {
            log.info("Remoção de instância ignorada: {}", e.getStatusCode());
        }
    }

    /** Instância do usuário atual; erro se ele não conectou o WhatsApp. */
    private String atual() {
        return instancias.doAtual().orElseThrow(() -> new BusinessException("WhatsApp não conectado."));
    }

    /**
     * Um grupo só (rota findGroupInfos). Mais leve que buscar todos. O tamanho vem de "size" ou,
     * se faltar, da lista de participantes. Vazio se a Evolution não achar o grupo.
     */
    public java.util.Optional<Group> fetchGroup(String jid) {
        Object res;
        try {
            res = http.get()
                    .uri(b -> b.path("/group/findGroupInfos/{i}").queryParam("groupJid", jid).build(atual()))
                    .retrieve().body(Object.class);
        } catch (HttpClientErrorException.NotFound e) {
            return java.util.Optional.empty();
        }
        if (res instanceof List<?> l) res = l.isEmpty() ? null : l.get(0);
        String id = Json.str(res, "id");
        if (id == null) return java.util.Optional.empty();
        Integer size = Json.at(res, "size") instanceof Number n ? n.intValue()
                : (Json.at(res, "participants") instanceof List<?> p ? p.size() : null);
        return java.util.Optional.of(new Group(id, Json.str(res, "subject"), size));
    }

    /** Todos os grupos. Lento com muitos grupos: use GroupDirectory (banco) para ler; isto é só para sincronizar. */
    public List<Group> fetchGroups() {
        Object res = http.get()
                .uri(b -> b.path("/group/fetchAllGroups/{i}").queryParam("getParticipants", "false").build(atual()))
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
        Object res = http.post().uri("/message/sendText/{i}", atual())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("number", jid, "text", text))
                .retrieve().body(Object.class);
        return Json.str(res, "key", "id");
    }
}
