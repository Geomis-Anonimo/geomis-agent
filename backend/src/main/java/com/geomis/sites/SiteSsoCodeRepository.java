package com.geomis.sites;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;

public interface SiteSsoCodeRepository extends JpaRepository<SiteSsoCode, String> {
    @Modifying
    @Query("delete from SiteSsoCode c where c.expiresAt < :now")
    int purge(OffsetDateTime now);
}
