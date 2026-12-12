package com.geomis.agent;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AgentConversationRepository extends JpaRepository<AgentConversation, String> {

    /** Recentes do painel: só conversas com mensagem, a mais nova primeiro. */
    List<AgentConversation> findByOwnerAndLastMessageAtNotNullOrderByLastMessageAtDesc(String owner, Pageable page);

    /** Conversa vazia que o dono já abriu: reaproveitada em vez de criar outra. */
    Optional<AgentConversation> findFirstByOwnerAndLastMessageAtIsNullOrderByCreatedAtDesc(String owner);

    /** Última conversa mexida (para herdar o modelo escolhido). */
    Optional<AgentConversation> findFirstByOwnerOrderByUpdatedAtDesc(String owner);
}
