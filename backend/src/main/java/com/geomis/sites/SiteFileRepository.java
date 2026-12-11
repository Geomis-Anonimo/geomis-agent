package com.geomis.sites;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface SiteFileRepository extends JpaRepository<SiteFile, Long> {
    List<SiteFile> findBySiteIdOrderByPathAsc(Long siteId);
    Optional<SiteFile> findBySiteIdAndPath(Long siteId, String path);
    long countBySiteId(Long siteId);

    @Query("select coalesce(sum(length(f.content)), 0) from SiteFile f where f.siteId = :siteId")
    long totalChars(Long siteId);
}
