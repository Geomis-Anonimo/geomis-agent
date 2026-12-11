package com.geomis.whatsapp;

import com.geomis.config.GeomisProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** Recebe eventos da Evolution. O segredo no caminho autentica a chamada. */
@RestController
public class WebhookController {

    private final MessageRouter router;
    private final byte[] secret;

    public WebhookController(MessageRouter router, GeomisProperties props) {
        this.router = router;
        this.secret = props.evolution().webhookSecret().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/webhook/evolution/{secret}")
    public ResponseEntity<Void> receive(@PathVariable("secret") String given, @RequestBody Map<String, Object> body) {
        // Comparação em tempo constante: não vaza o segredo por tempo de resposta
        if (!MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).build();
        }
        IncomingMessage.fromWebhook(body).ifPresent(router::dispatch);
        return ResponseEntity.ok().build();
    }
}
