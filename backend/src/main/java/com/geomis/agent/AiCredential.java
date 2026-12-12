package com.geomis.agent;

import jakarta.persistence.*;
import org.hibernate.annotations.TenantId;

import java.time.OffsetDateTime;

/** Chave de IA de um usuário (anthropic, openai ou compat). A chave fica criptografada. REGRAS.md 19.3. */
@Entity
@Table(name = "ai_credential")
public class AiCredential {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele. */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Column(nullable = false, updatable = false)
    private String provedor;

    @Column(name = "api_key_enc", nullable = false)
    private String apiKeyEnc;

    @Column(name = "key_hint")
    private String keyHint;

    @Column(name = "base_url")
    private String baseUrl;

    private String modelo;

    @Column(name = "atualizado_em", nullable = false)
    private OffsetDateTime atualizadoEm = OffsetDateTime.now();

    protected AiCredential() {}

    public AiCredential(String provedor) {
        this.provedor = provedor;
    }

    public void update(String apiKeyEnc, String keyHint, String baseUrl, String modelo) {
        this.apiKeyEnc = apiKeyEnc;
        this.keyHint = keyHint;
        this.baseUrl = baseUrl;
        this.modelo = modelo;
        this.atualizadoEm = OffsetDateTime.now();
    }

    public String getOwner() { return owner; }
    public String getProvedor() { return provedor; }
    public String getApiKeyEnc() { return apiKeyEnc; }
    public String getKeyHint() { return keyHint; }
    public String getBaseUrl() { return baseUrl; }
    public String getModelo() { return modelo; }
    public OffsetDateTime getAtualizadoEm() { return atualizadoEm; }
}
