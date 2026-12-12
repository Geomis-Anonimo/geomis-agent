package com.geomis.whatsapp;

import org.springframework.web.bind.annotation.*;

/** Configurações do sistema → WhatsApp para usuários (só admin: SecurityConfig exige ROLE_ADMIN em /api/sistema/**). */
@RestController
@RequestMapping("/api/sistema/whatsapp")
public class SistemaWhatsAppController {

    public record ConfigRequest(boolean ligado, int limite) {}

    private final WhatsAppUsuarios whatsapp;

    public SistemaWhatsAppController(WhatsAppUsuarios whatsapp) {
        this.whatsapp = whatsapp;
    }

    @GetMapping
    public WhatsAppUsuarios.Config get() {
        return whatsapp.config();
    }

    @PutMapping
    public WhatsAppUsuarios.Config put(@RequestBody ConfigRequest req) {
        return whatsapp.configurar(req.ligado(), req.limite());
    }
}
