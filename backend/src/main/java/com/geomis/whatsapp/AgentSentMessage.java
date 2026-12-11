package com.geomis.whatsapp;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "agent_sent_message")
public class AgentSentMessage {
    @Id
    @Column(name = "message_id")
    private String messageId;

    @Column(name = "sent_at", nullable = false)
    private OffsetDateTime sentAt = OffsetDateTime.now();

    protected AgentSentMessage() {}

    public AgentSentMessage(String messageId) {
        this.messageId = messageId;
    }
}
