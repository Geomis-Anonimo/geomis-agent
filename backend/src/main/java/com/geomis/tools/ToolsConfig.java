package com.geomis.tools;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ToolsConfig {
    /** Chave única (MCP_ENCRYPTION_KEY) para segredos guardados no banco: MCPs, webhook do Discord, VAPID. */
    @Bean
    CredentialCipher credentialCipher(com.geomis.config.GeomisProperties props) {
        return new CredentialCipher(props.mcpEncryptionKey());
    }

    @Bean
    RunRegistry runRegistry() {
        return new RunRegistry(Clock.systemUTC());
    }
}
