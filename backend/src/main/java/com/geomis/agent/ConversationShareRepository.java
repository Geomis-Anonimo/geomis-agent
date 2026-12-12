package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConversationShareRepository extends JpaRepository<ConversationShare, ConversationShare.Key> {
    List<ConversationShare> findByConversationId(String conversationId);

    boolean existsByConversationIdAndEmail(String conversationId, String email);

    void deleteByConversationId(String conversationId);
}
