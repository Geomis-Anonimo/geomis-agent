package com.geomis.agent;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

/** Conversas não têm @TenantId: o acesso (dono, compartilhada, pública) é conferido no ConversationService. */
public interface AgentConversationRepository extends JpaRepository<AgentConversation, String> {

    /**
     * Recentes do painel: as conversas do usuário, as compartilhadas com ele e as públicas.
     * Só conversas do painel com mensagem, a mais nova primeiro.
     */
    @Query("select c from AgentConversation c where c.conversationId like 'web:%' and c.lastMessageAt is not null and ("
            + "c.owner = :email or c.visibilidade = 'PUBLICO' or (c.visibilidade = 'COMPARTILHADO' and exists ("
            + "select 1 from ConversationShare s where s.conversationId = c.conversationId and s.email = :email))) "
            + "order by c.lastMessageAt desc")
    List<AgentConversation> recentes(String email, Pageable page);

    /** Só as do próprio usuário (a conversa que o painel abre sem escolha). */
    @Query("select c from AgentConversation c where c.conversationId like 'web:%' and c.lastMessageAt is not null "
            + "and c.owner = :owner order by c.lastMessageAt desc")
    List<AgentConversation> minhasRecentes(String owner, Pageable page);

    /** Conversa vazia que o dono já abriu: reaproveitada em vez de criar outra. */
    @Query("select c from AgentConversation c where c.conversationId like 'web:%' and c.lastMessageAt is null "
            + "and c.owner = :owner order by c.createdAt desc limit 1")
    Optional<AgentConversation> vaziaDoDono(String owner);

    /** Última conversa mexida (para herdar o modelo escolhido). */
    Optional<AgentConversation> findFirstByOwnerOrderByUpdatedAtDesc(String owner);
}
