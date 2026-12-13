package com.geomis.whatsapp;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Conversa ativa de um chat do WhatsApp (REGRAS.md 11.1). Sem linha: o chat usa a conversa própria (id = JID). */
@Entity
@Table(name = "whatsapp_chat_link")
public class ChatLink {
    @Id
    @Column(name = "chat_jid")
    private String chatJid;

    @Column(name = "conversation_id", nullable = false)
    private String conversationId;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected ChatLink() {}

    public ChatLink(String chatJid, String conversationId) {
        this.chatJid = chatJid;
        this.conversationId = conversationId;
    }

    public String getConversationId() { return conversationId; }

    public void setConversationId(String id) {
        this.conversationId = id;
        this.updatedAt = OffsetDateTime.now();
    }
}
