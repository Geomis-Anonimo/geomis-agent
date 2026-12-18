package com.geomis.agent;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

public interface ConversationMessageRepository extends JpaRepository<ConversationMessage, Long> {

    /** Mais recentes primeiro; quem chama inverte para ordem cronológica. Sem os comentários (o agente não lê). */
    List<ConversationMessage> findByConversationIdAndCreatedAtAfterAndRoleInOrderByCreatedAtDesc(
            String conversationId, OffsetDateTime since, Collection<String> roles, Pageable page);

    List<ConversationMessage> findByConversationIdOrderByCreatedAtDesc(String conversationId, Pageable page);

    java.util.Optional<ConversationMessage> findFirstByConversationIdAndRoleOrderByIdDesc(String conversationId, String role);

    long countByConversationId(String conversationId);

    void deleteByConversationId(String conversationId);
}
