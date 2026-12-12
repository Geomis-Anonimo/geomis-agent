package com.geomis.agent;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;

public interface ConversationMessageRepository extends JpaRepository<ConversationMessage, Long> {

    /** Mais recentes primeiro; quem chama inverte para ordem cronológica. */
    List<ConversationMessage> findByConversationIdAndCreatedAtAfterOrderByCreatedAtDesc(
            String conversationId, OffsetDateTime since, Pageable page);

    List<ConversationMessage> findByConversationIdOrderByCreatedAtDesc(String conversationId, Pageable page);

    void deleteByConversationId(String conversationId);
}
