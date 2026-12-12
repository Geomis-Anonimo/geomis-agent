package com.geomis.whatsapp;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Instância da Evolution de um usuário (REGRAS.md 19.5). O admin principal usa EVOLUTION_INSTANCE e não tem linha. */
@Entity
@Table(name = "whatsapp_instancia")
public class WhatsAppInstancia {
    @Id
    private String owner;

    @Column(nullable = false, updatable = false)
    private String instancia;

    @Column(name = "criado_em", nullable = false, updatable = false)
    private OffsetDateTime criadoEm = OffsetDateTime.now();

    protected WhatsAppInstancia() {}

    public WhatsAppInstancia(String owner, String instancia) {
        this.owner = owner;
        this.instancia = instancia;
    }

    public String getOwner() { return owner; }
    public String getInstancia() { return instancia; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }
}
