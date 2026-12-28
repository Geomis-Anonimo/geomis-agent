package com.geomis.sites;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** Sempre consultado com o siteId de um site do usuário atual. */
public interface SiteFileVersaoRepository extends JpaRepository<SiteFileVersao, Long> {

    /** Versão sem o conteúdo (para listar). */
    interface Resumo {
        Long getId();
        int getSize();
        OffsetDateTime getCreatedAt();
    }

    @Query("select v.id as id, length(v.content) as size, v.createdAt as createdAt from SiteFileVersao v "
            + "where v.siteId = :siteId and v.path = :path order by v.id desc")
    List<Resumo> resumos(Long siteId, String path);

    Optional<SiteFileVersao> findByIdAndSiteIdAndPath(Long id, Long siteId, String path);
}
