package com.geomis.tools;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.List;

public interface ToolApprovalRepository extends JpaRepository<ToolApproval, Long> {
    List<ToolApproval> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<ToolApproval> findByStatusOrderByCreatedAtAsc(String status);

    /** Troca pending -> decisão de forma atômica. 0 = já decidida ou expirada. */
    @Modifying(clearAutomatically = true)
    @Query("update ToolApproval a set a.status = :decision, a.decidedAt = :now "
            + "where a.id = :id and a.status = 'pending' and a.expiresAt > :now")
    int claim(long id, String decision, OffsetDateTime now);

    @Modifying(clearAutomatically = true)
    @Query("update ToolApproval a set a.status = 'expired', a.decidedAt = :now "
            + "where a.status = 'pending' and a.expiresAt < :now")
    int expire(OffsetDateTime now);
}
