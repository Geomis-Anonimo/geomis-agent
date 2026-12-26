package com.geomis.metricas;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * {@code /health} para o monitor externo (REGRAS.md 22.12): só status e versão, nenhum dado. Chega ao mundo pelo web
 * (o backend continua exigindo o X-Service-Token). O resultado vale por 10 s, para o endpoint público não virar
 * consulta ao banco a cada chamada.
 */
@RestController
public class HealthController {
    private final SaudeSistema saude;
    private final String versao;
    private Instant testadoEm = Instant.EPOCH;
    private boolean ok;

    public HealthController(SaudeSistema saude) {
        this.saude = saude;
        String v = HealthController.class.getPackage().getImplementationVersion(); // vem do MANIFEST do jar
        this.versao = v == null ? "dev" : v;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        boolean bem = testar();
        return ResponseEntity.status(bem ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("status", bem ? "ok" : "erro", "versao", versao));
    }

    private synchronized boolean testar() {
        if (testadoEm.plusSeconds(10).isBefore(Instant.now())) {
            ok = saude.bancoResponde();
            testadoEm = Instant.now();
        }
        return ok;
    }
}
