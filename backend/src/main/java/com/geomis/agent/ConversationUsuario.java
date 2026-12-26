package com.geomis.agent;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;

/** Estado de uma conversa para uma pessoa: arquivada (só para ela) ou, se participante, que saiu (REGRAS.md 11.1). */
@Entity
@Table(name = "agent_conversation_usuario")
@IdClass(ConversationUsuario.Key.class)
public class ConversationUsuario {
    public static class Key implements Serializable {
        private String conversationId;
        private String email;

        public Key() {}

        public Key(String conversationId, String email) {
            this.conversationId = conversationId;
            this.email = email;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(conversationId, k.conversationId) && Objects.equals(email, k.email);
        }

        @Override public int hashCode() { return Objects.hash(conversationId, email); }
    }

    @Id
    @Column(name = "conversation_id")
    private String conversationId;

    @Id
    private String email;

    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;

    @Column(name = "saiu_em")
    private OffsetDateTime saiuEm;

    protected ConversationUsuario() {}

    public ConversationUsuario(String conversationId, String email) {
        this.conversationId = conversationId;
        this.email = email;
    }

    public String getConversationId() { return conversationId; }
    public OffsetDateTime getArchivedAt() { return archivedAt; }
    public OffsetDateTime getSaiuEm() { return saiuEm; }

    /** Arquivar de novo mantém a data do primeiro arquivamento. */
    void archive() {
        if (archivedAt == null) archivedAt = OffsetDateTime.now();
    }

    void restore() { archivedAt = null; }

    void sair() {
        archivedAt = null;
        saiuEm = OffsetDateTime.now();
    }
}
