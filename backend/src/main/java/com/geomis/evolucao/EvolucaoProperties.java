package com.geomis.evolucao;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Evolução do código pelo painel (REGRAS.md, 18). Tudo opcional: sem token, o módulo responde "não configurado".
 *
 * Produção: githubToken + repo + hmlUrl + hmlSsoPrivateKey (assina a entrada na homologação).
 * Homologação: só hmlSsoPublicKey (confere a entrada). A chave privada NUNCA vai para a homologação.
 */
@ConfigurationProperties(prefix = "geomis.evolucao")
public record EvolucaoProperties(
        /** Token fine-grained só deste repositório: Contents, Pull requests e Actions (escrita). */
        String githubToken,
        /** dono/repo. */
        String repo,
        /** Endereço da homologação, ex.: https://geomis-agent-hml.geomistechnologies.tech */
        String hmlUrl,
        /** Ed25519 PKCS#8 em Base64 (só produção). */
        String hmlSsoPrivateKey,
        /** Ed25519 X.509 em Base64 (só homologação). */
        String hmlSsoPublicKey
) {
    public boolean configured() {
        return githubToken != null && !githubToken.isBlank() && repo != null && !repo.isBlank();
    }
}
