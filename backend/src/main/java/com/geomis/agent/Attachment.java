package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Anexo do chat: só o texto extraído do arquivo (o arquivo em si não é guardado). */
@Entity
@Table(name = "agent_attachment")
public class Attachment {
    @Id private UUID id;
    @Column(nullable = false) private String owner;
    @Column(nullable = false) private String nome;
    @Column(nullable = false) private String tipo;
    @Column(nullable = false) private int chars;
    @Column(nullable = false, columnDefinition = "text") private String texto;
    @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt;

    protected Attachment() {}

    public Attachment(String owner, String nome, String tipo, String texto) {
        this.id = UUID.randomUUID();
        this.owner = owner;
        this.nome = nome;
        this.tipo = tipo;
        this.texto = texto;
        this.chars = texto.length();
        this.createdAt = OffsetDateTime.now();
    }

    public UUID getId() { return id; }
    public String getOwner() { return owner; }
    public String getNome() { return nome; }
    public String getTipo() { return tipo; }
    public int getChars() { return chars; }
    public String getTexto() { return texto; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
