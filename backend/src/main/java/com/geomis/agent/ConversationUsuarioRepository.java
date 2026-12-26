package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ConversationUsuarioRepository extends JpaRepository<ConversationUsuario, ConversationUsuario.Key> {
    List<ConversationUsuario> findByEmailAndArchivedAtIsNotNull(String email);

    boolean existsByConversationIdAndEmailAndArchivedAtIsNotNull(String conversationId, String email);

    boolean existsByConversationIdAndEmailAndSaiuEmIsNotNull(String conversationId, String email);

    /** O dono mexeu no compartilhamento: quem tinha saído pode ser incluído de novo. */
    @Modifying
    @Query("delete from ConversationUsuario u where u.conversationId = :conversationId and u.saiuEm is not null")
    void esquecerSaidas(String conversationId);
}
