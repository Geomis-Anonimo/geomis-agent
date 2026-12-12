package com.geomis.agent;

import jakarta.persistence.*;

import java.io.Serializable;
import java.util.Objects;

/** Com quem uma conversa COMPARTILHADA está compartilhada (REGRAS.md 19.4). */
@Entity
@Table(name = "agent_conversation_share")
@IdClass(ConversationShare.Key.class)
public class ConversationShare {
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

    protected ConversationShare() {}

    public ConversationShare(String conversationId, String email) {
        this.conversationId = conversationId;
        this.email = email;
    }

    public String getConversationId() { return conversationId; }
    public String getEmail() { return email; }
}
