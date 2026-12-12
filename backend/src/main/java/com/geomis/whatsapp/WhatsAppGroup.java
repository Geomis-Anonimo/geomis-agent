package com.geomis.whatsapp;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Grupo do WhatsApp conectado, guardado no banco do Geomis (ver GroupDirectory). */
@Entity
@Table(name = "whatsapp_group")
public class WhatsAppGroup {
    @Id
    private String jid;

    @Column(nullable = false)
    private String name;

    private Integer size;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected WhatsAppGroup() {}

    public WhatsAppGroup(String jid) {
        this.jid = jid;
    }

    /** Atualiza com o que a Evolution informou. Tamanho desconhecido não apaga o que já se sabia. */
    public void update(String name, Integer size) {
        this.name = name == null || name.isBlank() ? (this.name == null ? "(sem nome)" : this.name)
                : (name.length() > 200 ? name.substring(0, 200) : name);
        if (size != null) this.size = size;
        this.updatedAt = OffsetDateTime.now();
    }

    public String getJid() { return jid; }
    public String getName() { return name; }
    public Integer getSize() { return size; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }

    public EvolutionClient.Group toGroup() {
        return new EvolutionClient.Group(jid, name, size);
    }
}
