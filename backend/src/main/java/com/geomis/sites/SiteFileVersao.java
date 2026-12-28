package com.geomis.sites;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Conteúdo que um arquivo de site tinha antes de uma gravação. */
@Entity
@Table(name = "site_file_versao")
public class SiteFileVersao {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "site_id", nullable = false) private Long siteId;
    @Column(nullable = false) private String path;
    @Column(nullable = false) private String content;
    @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt = OffsetDateTime.now();

    protected SiteFileVersao() {}

    public SiteFileVersao(Long siteId, String path, String content) {
        this.siteId = siteId;
        this.path = path;
        this.content = content;
    }

    public Long getId() { return id; }
    public Long getSiteId() { return siteId; }
    public String getPath() { return path; }
    public String getContent() { return content; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
