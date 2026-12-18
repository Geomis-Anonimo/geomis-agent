package com.geomis.agent;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "conversation_message")
public class ConversationMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    private String conversationId;

    @Column(nullable = false)
    private String role;

    @Column(nullable = false)
    private String content;

    private String provider;

    private String model;

    /** E-mail de quem escreveu (mensagens "user" e "comment"). Null nas respostas do agente. */
    private String author;

    /** Etapas da resposta (JSON: ferramentas usadas e textos entre elas), só nas respostas do agente no painel. */
    @Column(columnDefinition = "TEXT")
    private String steps;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected ConversationMessage() {}

    public ConversationMessage(String conversationId, String role, String content, String provider, String model,
                               String author) {
        this.author = author;
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.provider = provider;
        this.model = model;
    }

    public Long getId() { return id; }
    public String getRole() { return role; }
    public String getContent() { return content; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public String getAuthor() { return author; }
    public String getSteps() { return steps; }
    public void setSteps(String steps) { this.steps = steps; }
}
