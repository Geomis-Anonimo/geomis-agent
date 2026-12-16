package com.geomis.agent;

import com.geomis.config.GeomisProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * "Testar conexão" das chaves de IA (REGRAS.md 19.3): pede ao agente uma chamada mínima ao provedor.
 * A chave vai só na requisição interna ao agente; a resposta traz só status e mensagem (sem a chave).
 */
@Component
public class TesteDeConexao {
    /** Resposta do agente: kind = ok | auth | credit | rate | model | network | other. */
    public record Resultado(boolean ok, String kind, Integer status, String message) {}

    /** Quem faz a chamada (o agente). Separado para testar sem rede. */
    @FunctionalInterface
    interface Chamada {
        Resultado testar(Map<String, Object> corpo);
    }

    private final Chamada chamada;

    @Autowired
    public TesteDeConexao(GeomisProperties props) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(3));
        rf.setReadTimeout(Duration.ofSeconds(75)); // Gemini: lista + geração com até 3 tentativas, cada uma até 15 s
        RestClient http = RestClient.builder().baseUrl(props.agentUrl()).requestFactory(rf)
                .defaultHeader("X-Internal-Token", props.internalToken()).build();
        this.chamada = corpo -> http.post().uri("/v1/test").contentType(MediaType.APPLICATION_JSON)
                .body(corpo).retrieve().body(Resultado.class);
    }

    TesteDeConexao(Chamada chamada) {
        this.chamada = chamada;
    }

    /** @param provedorDaConversa claude | openai | gemini | deepseek | compat */
    public Resultado testar(String provedorDaConversa, String apiKey, String baseUrl, String modelo) {
        Map<String, Object> corpo = new HashMap<>();
        corpo.put("provider", provedorDaConversa);
        corpo.put("apiKey", apiKey);
        if (baseUrl != null) corpo.put("baseUrl", baseUrl);
        if (modelo != null) corpo.put("model", modelo);
        try {
            Resultado r = chamada.testar(corpo);
            if (r == null || r.message() == null) return falha("O agente não respondeu ao teste.");
            return r;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            org.slf4j.LoggerFactory.getLogger(TesteDeConexao.class).warn("Agente respondeu HTTP {} ao teste de conexão", e.getStatusCode().value());
            return falha("O agente recusou o teste (HTTP " + e.getStatusCode().value() + "). Se acabou de atualizar o sistema, aguarde o agente reiniciar e tente de novo.");
        } catch (Exception e) {
            // Só o tipo do erro: a mensagem de uma exceção de HTTP poderia citar a requisição
            org.slf4j.LoggerFactory.getLogger(TesteDeConexao.class).warn("Teste de conexão sem resposta do agente ({})", causa(e));
            return falha("Não consegui falar com o agente para testar a conexão (" + motivo(e) + ").");
        }
    }

    /** Percorre as causas: o tipo mais interno diz se foi tempo, conexão ou leitura da resposta. */
    private static Throwable raiz(Throwable e) {
        Throwable t = e;
        for (int i = 0; i < 8 && t.getCause() != null; i++) t = t.getCause();
        return t;
    }

    private static String causa(Throwable e) {
        return e.getClass().getSimpleName() + " <- " + raiz(e).getClass().getSimpleName();
    }

    /** Motivo curto e sem dados sensíveis, para o dono saber o que olhar. */
    private static String motivo(Throwable e) {
        Throwable r = raiz(e);
        if (r instanceof java.net.SocketTimeoutException || r instanceof java.net.http.HttpTimeoutException)
            return "tempo esgotado esperando o agente";
        if (r instanceof java.net.ConnectException || r instanceof java.net.UnknownHostException || r instanceof java.net.NoRouteToHostException)
            return "agente inacessível na rede interna: confira AGENT_URL e se o agente está no ar";
        if (e instanceof org.springframework.web.client.RestClientException && !(r instanceof java.io.IOException))
            return "resposta do agente em formato inesperado";
        return "erro " + r.getClass().getSimpleName();
    }

    private static Resultado falha(String msg) {
        return new Resultado(false, "other", null, msg);
    }
}
