package com.geomis.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@ConfigurationProperties(prefix = "geomis")
public record GeomisProperties(
        String jwtSecret,
        /** E-mails autorizados a entrar, separados por vírgula. */
        String allowedEmails,
        /** Segredo do HMAC dos códigos de login. */
        String otpSecret,
        /** Remetente dos e-mails (a conta do Gmail). */
        String mailFrom,
        /** Token que o BFF (Next) envia em toda chamada ao backend. */
        String serviceToken,
        String ownerNumber,
        /** Token backend -> agente. */
        String internalToken,
        /** Token agente -> backend (/internal/**). */
        String agentToken,
        /** Chave AES-256 (64 hex) das credenciais de MCP. */
        String mcpEncryptionKey,
        String agentUrl,
        /** Modelo padrão de conversa nova (apelido do ModelCatalog). */
        String agentDefaultModel,
        /** Para onde trocar sozinho quando o provedor atual bater no limite (vazio = não troca). */
        String agentFallbackModel,
        /** Token do GitHub (fine-grained, só o monorepo, Contents: read/write) para versionar sites. Opcional. */
        String githubToken,
        /** dono/repo do monorepo. */
        String githubRepo,
        /** Branch dos sites (nunca main). */
        String githubSitesBranch,
        Evolution evolution
) {
    public record Evolution(
            String url,
            String apiKey,
            String instance,
            String webhookSecret,
            String webhookBaseUrl
    ) {}

    public Set<String> allowedEmailSet() {
        if (allowedEmails == null) return Set.of();
        return Arrays.stream(allowedEmails.split(","))
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
