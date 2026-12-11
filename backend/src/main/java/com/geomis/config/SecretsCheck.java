package com.geomis.config;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

/** Recusa subir com segredo fraco, ausente ou sem e-mail autorizado. */
@Component
public class SecretsCheck {
    private static final int MIN = 32;
    private final GeomisProperties props;

    public SecretsCheck(GeomisProperties props) {
        this.props = props;
    }

    @PostConstruct
    void validate() {
        require("JWT_SECRET", props.jwtSecret());
        require("OTP_SECRET", props.otpSecret());
        require("SERVICE_TOKEN", props.serviceToken());
        require("WEBHOOK_SECRET", props.evolution().webhookSecret());
        require("INTERNAL_TOKEN", props.internalToken());
        require("AGENT_TOKEN", props.agentToken());
        if (props.mcpEncryptionKey() == null || !props.mcpEncryptionKey().matches("[0-9a-fA-F]{64}")) {
            throw new IllegalStateException("MCP_ENCRYPTION_KEY precisa ter 64 caracteres hex (openssl rand -hex 32).");
        }
        require("EVOLUTION_API_KEY", props.evolution().apiKey());
        if (props.allowedEmailSet().isEmpty()) {
            throw new IllegalStateException("ALLOWED_EMAILS vazio: ninguém conseguiria entrar.");
        }
        if (props.mailFrom() == null || props.mailFrom().isBlank()) {
            throw new IllegalStateException("MAIL_FROM/SMTP_USERNAME vazio: não há como enviar o código de login.");
        }
        if (distinct(props.jwtSecret(), props.otpSecret(), props.serviceToken(),
                props.internalToken(), props.agentToken(), props.mcpEncryptionKey(),
                props.evolution().webhookSecret())) return;
        throw new IllegalStateException("Use um segredo diferente para cada variável (JWT, OTP, SERVICE, INTERNAL, AGENT, MCP, WEBHOOK).");
    }

    private static boolean distinct(String... values) {
        return java.util.Arrays.stream(values).distinct().count() == values.length;
    }

    private static void require(String name, String value) {
        if (value == null || value.length() < MIN || value.startsWith("dev-")) {
            throw new IllegalStateException(name + " ausente ou fraco: use ao menos " + MIN
                    + " caracteres aleatórios (openssl rand -hex 32).");
        }
    }
}
