package com.geomis.whatsapp;

import com.geomis.common.Json;
import com.geomis.config.GeomisProperties;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Optional;

/**
 * Recebe eventos da Evolution. O segredo no caminho autentica a chamada.
 * Cada instância é de um usuário (REGRAS.md 19.5): o evento é processado como o dono da instância.
 */
@RestController
public class WebhookController {

    private final MessageRouter router;
    private final GroupDirectory groups;
    private final Instancias instancias;
    private final UsuarioService usuarios;
    private final byte[] secret;

    public WebhookController(MessageRouter router, GroupDirectory groups, Instancias instancias, UsuarioService usuarios,
                             GeomisProperties props) {
        this.router = router;
        this.groups = groups;
        this.instancias = instancias;
        this.usuarios = usuarios;
        this.secret = props.evolution().webhookSecret().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/webhook/evolution/{secret}")
    public ResponseEntity<Void> receive(@PathVariable("secret") String given, @RequestBody Map<String, Object> body) {
        // Comparação em tempo constante: não vaza o segredo por tempo de resposta
        if (!MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).build();
        }
        Optional<String> owner = dono(Json.str(body, "instance"));
        if (owner.isEmpty()) return ResponseEntity.ok().build(); // instância desconhecida ou usuário sem acesso: ignora
        Atual.como(owner.get(), () -> {
            IncomingMessage.fromWebhook(body).ifPresent(router::dispatch);
            // Grupos e conexão: mantêm a tabela whatsapp_group atualizada (processado fora desta thread)
            groups.onGroupEvent(WebhookEvents.groupJids(body));
            if ("open".equals(WebhookEvents.connectionState(body))) groups.onConnected();
        });
        return ResponseEntity.ok().build();
    }

    /** Dono da instância, se ainda pode usar o WhatsApp (ativo; usuário comum só com o WhatsApp para usuários ligado). */
    Optional<String> dono(String instance) {
        return instancias.donoDa(instance)
                .filter(usuarios::podeEntrar)
                .filter(e -> usuarios.isAdmin(e) || instancias.usuariosLigado());
    }
}
