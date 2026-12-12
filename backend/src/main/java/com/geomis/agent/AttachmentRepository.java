package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.UUID;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {
    @Modifying
    @Query("delete from Attachment a where a.createdAt < :limite")
    int deleteOlderThan(OffsetDateTime limite);
}
