package com.geomis.docs;

import jakarta.persistence.*;
import org.hibernate.annotations.TenantId;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

/** Versão anterior de um arquivo da área do agente (REGRAS.md 15.3). Guardada antes de cada gravação que muda o conteúdo. */
@Entity
@Table(name = "doc_versao")
public class DocVersao {
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false) private String path;
    private String content;
    @Column(name = "size_bytes", nullable = false) private int sizeBytes;
    @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt = OffsetDateTime.now();

    protected DocVersao() {}

    public DocVersao(String path, String content) {
        this.path = path;
        this.content = content;
        this.sizeBytes = content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
    }

    public Long getId() { return id; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getContent() { return content; }
    public int getSizeBytes() { return sizeBytes; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public String getOwner() { return owner; }
}
