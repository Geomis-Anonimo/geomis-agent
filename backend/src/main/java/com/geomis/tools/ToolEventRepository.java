package com.geomis.tools;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;

public interface ToolEventRepository extends JpaRepository<ToolEvent, Long> {
    List<ToolEvent> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<ToolEvent> findByConversationIdAndCreatedAtAfterOrderByCreatedAtDesc(
            String conversationId, OffsetDateTime after, Pageable pageable);
}
