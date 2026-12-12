package com.geomis.whatsapp;

import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * WhatsApp dos usuários (REGRAS.md 19.5): o admin liga/desliga e define o limite de números.
 * Desligar desconecta e apaga as instâncias dos usuários; o número do admin principal nunca é afetado.
 */
@Service
public class WhatsAppUsuarios {
    private static final Logger log = LoggerFactory.getLogger(WhatsAppUsuarios.class);

    public record Config(boolean ligado, int limite, long conectados) {}

    private final Instancias instancias;
    private final EvolutionClient evolution;
    private final UsuarioService usuarios;

    public WhatsAppUsuarios(Instancias instancias, EvolutionClient evolution, UsuarioService usuarios) {
        this.instancias = instancias;
        this.evolution = evolution;
        this.usuarios = usuarios;
    }

    public Config config() {
        return new Config(instancias.usuariosLigado(), instancias.limite(), instancias.quantasDeUsuarios());
    }

    public Config configurar(boolean ligado, int limite) {
        instancias.configurar(ligado, limite);
        if (!ligado) {
            for (Map.Entry<String, String> e : instancias.todas().entrySet()) {
                // admins conectam o próprio número mesmo com a opção desligada
                if (instancias.ehPrincipal(e.getKey()) || usuarios.isAdmin(e.getKey())) continue;
                desligar(e.getKey(), e.getValue());
            }
        }
        return config();
    }

    /** Usuário bloqueado ou removido: o WhatsApp dele é desconectado e a instância apagada. */
    @EventListener
    public void onUsuarioSaiu(UsuarioService.UsuarioSaiu e) {
        if (instancias.ehPrincipal(e.email())) return;
        Atual.sistema(() -> instancias.de(e.email())).ifPresent(inst -> desligar(e.email(), inst));
    }

    private void desligar(String owner, String instance) {
        try {
            evolution.deleteInstance(instance);
        } catch (Exception ex) {
            log.warn("Não consegui apagar uma instância na Evolution: {}", ex.getClass().getSimpleName());
        }
        instancias.esquecer(owner);
    }
}
