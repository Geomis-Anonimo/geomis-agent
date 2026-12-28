package com.geomis.sites;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface SiteRepository extends JpaRepository<Site, Long> {
    Optional<Site> findBySlug(String slug);
    boolean existsBySlug(String slug);

    /** Trava o site até o fim da transação: gravações simultâneas dos arquivos dele entram em fila. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Site s where s.id = :id")
    Optional<Site> travar(Long id);

    List<Site> findAllByOrderByAtualizadoEmDesc();
}
