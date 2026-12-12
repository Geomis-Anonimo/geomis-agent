package com.geomis.docs;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

@Entity
@Table(name = "doc_node")
public class DocNode {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true) private String path;
    @Column(name = "is_folder", nullable = false) private boolean folder;
    private String content;
    @Column(name = "size_bytes", nullable = false) private int sizeBytes;
    @Column(name = "updated_at", nullable = false) private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected DocNode() {}

    public DocNode(String path, boolean folder) {
        this.path = path;
        this.folder = folder;
    }

    public void setContent(String content) {
        this.content = content;
        this.sizeBytes = content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
        this.updatedAt = OffsetDateTime.now();
    }

    public void setPath(String path) {
        this.path = path;
        this.updatedAt = OffsetDateTime.now();
    }

    public Long getId() { return id; }
    public String getPath() { return path; }
    public boolean isFolder() { return folder; }
    public String getContent() { return content; }
    public int getSizeBytes() { return sizeBytes; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }

    public String getOwner() { return owner; }
}
