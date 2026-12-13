package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.UUID;

public interface ImageRepository extends JpaRepository<Image, UUID> {
    @Modifying
    @Query("delete from Image i where i.createdAt < :limite")
    int deleteOlderThan(OffsetDateTime limite);
}
