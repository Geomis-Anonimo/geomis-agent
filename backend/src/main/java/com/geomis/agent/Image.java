package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Imagem enviada no chat (REGRAS.md 13.2.3). O dono é conferido em toda leitura (ImageService.owned). */
@Entity
@Table(name = "agent_image")
public class Image {
    @Id private UUID id;
    @Column(nullable = false) private String owner;
    @Column(nullable = false) private String nome;
    @Column(nullable = false) private String mime;
    @Column(nullable = false) private int bytes;
    @Column(nullable = false, columnDefinition = "bytea") private byte[] dados;
    @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt;

    protected Image() {}

    public Image(String owner, String nome, String mime, byte[] dados) {
        this.id = UUID.randomUUID();
        this.owner = owner;
        this.nome = nome;
        this.mime = mime;
        this.dados = dados;
        this.bytes = dados.length;
        this.createdAt = OffsetDateTime.now();
    }

    public UUID getId() { return id; }
    public String getOwner() { return owner; }
    public String getNome() { return nome; }
    public String getMime() { return mime; }
    public int getBytes() { return bytes; }
    public byte[] getDados() { return dados; }
}
