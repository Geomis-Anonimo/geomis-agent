package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/**
 * Padrão de modelo e esforço de um dono, usado nas conversas novas (Configurações → Modelo).
 * Sem @TenantId de propósito: o acesso é sempre pelo e-mail do usuário atual (ModeloService), como as conversas.
 */
@Entity
@Table(name = "agent_default_model")
public class AgentDefault {
    @Id
    @Column(name = "owner")
    private String owner;

    @Column(name = "model_alias", nullable = false)
    private String modelAlias;

    private String effort;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected AgentDefault() {}

    public AgentDefault(String owner, String modelAlias, String effort) {
        this.owner = owner;
        update(modelAlias, effort);
    }

    public void update(String modelAlias, String effort) {
        this.modelAlias = modelAlias;
        this.effort = effort;
        this.updatedAt = OffsetDateTime.now();
    }

    public String getOwner() { return owner; }
    public String getModelAlias() { return modelAlias; }
    public String getEffort() { return effort; }
}
