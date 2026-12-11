package com.geomis.sites;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "site_file")
public class SiteFile {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "site_id", nullable = false) private Long siteId;
    @Column(nullable = false) private String path;
    @Column(nullable = false) private String content;
    @Column(name = "updated_at", nullable = false) private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected SiteFile() {}

    public SiteFile(Long siteId, String path, String content) {
        this.siteId = siteId;
        this.path = path;
        this.content = content;
    }

    public void setContent(String content) {
        this.content = content;
        this.updatedAt = OffsetDateTime.now();
    }

    public Long getId() { return id; }
    public Long getSiteId() { return siteId; }
    public String getPath() { return path; }
    public String getContent() { return content; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
}
