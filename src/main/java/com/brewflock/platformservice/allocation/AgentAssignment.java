package com.brewflock.platformservice.allocation;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "agent_assignments", indexes = {
        @Index(name = "idx_agent_id_created_at", columnList = "agent_id,created_at"),
        @Index(name = "idx_conversation_id", columnList = "conversation_id")
})
public class AgentAssignment {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "agent_assignment_seq")
    @SequenceGenerator(name = "agent_assignment_seq", sequenceName = "agent_assignment_seq", allocationSize = 50)
    private Long id;

    @Column(nullable = false)
    private Long agentId;

    @Column(nullable = false)
    private Long conversationId;

    @Column(nullable = false)
    private Long inboxId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "unassigned_at")
    private LocalDateTime unassignedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public AgentAssignment() {}

    public AgentAssignment(Long id, Long agentId, Long conversationId, Long inboxId, LocalDateTime createdAt, LocalDateTime unassignedAt) {
        this.id = id;
        this.agentId = agentId;
        this.conversationId = conversationId;
        this.inboxId = inboxId;
        this.createdAt = createdAt;
        this.unassignedAt = unassignedAt;
    }

    // Manual Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }

    public Long getConversationId() { return conversationId; }
    public void setConversationId(Long conversationId) { this.conversationId = conversationId; }

    public Long getInboxId() { return inboxId; }
    public void setInboxId(Long inboxId) { this.inboxId = inboxId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUnassignedAt() { return unassignedAt; }
    public void setUnassignedAt(LocalDateTime unassignedAt) { this.unassignedAt = unassignedAt; }
}