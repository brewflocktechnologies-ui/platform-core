package com.brewflock.platformservice.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * platform.chat_conversation. This service never creates conversations; it only changes who a
 * conversation is assigned to. Columns it does not need (workspace, channel, contact) are not mapped.
 */
@Entity
@Table(name = "chat_conversation")
public class ChatConversation {
    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, updatable = false)
    private UUID inboxId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ConversationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AssignmentStatus assignmentStatus;

    private UUID assignedAgentId;

    @Column(nullable = false, updatable = false)
    private int priority;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private long version;

    @Column(nullable = false)
    private String updatedBy;

    protected ChatConversation() {
        // Required by JPA
    }

    @SuppressWarnings("java:S107") // one argument per column; only tests build one
    public ChatConversation(UUID id, UUID tenantId, UUID inboxId, ConversationStatus status,
                            AssignmentStatus assignmentStatus, UUID assignedAgentId, int priority, Instant createdAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.inboxId = inboxId;
        this.status = status;
        this.assignmentStatus = assignmentStatus;
        this.assignedAgentId = assignedAgentId;
        this.priority = priority;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getInboxId() { return inboxId; }
    public ConversationStatus getStatus() { return status; }
    public AssignmentStatus getAssignmentStatus() { return assignmentStatus; }
    public UUID getAssignedAgentId() { return assignedAgentId; }
    public int getPriority() { return priority; }
    public Instant getCreatedAt() { return createdAt; }
    public long getVersion() { return version; }
    public String getUpdatedBy() { return updatedBy; }

    /** Open or pending, and no agent holds it yet. A queued conversation is assignable. */
    public boolean isAssignable() {
        return assignmentStatus != AssignmentStatus.ASSIGNED
                && (status == ConversationStatus.OPEN || status == ConversationStatus.PENDING);
    }

    public void assignTo(UUID agentId, String updatedBy) {
        this.assignedAgentId = agentId;
        this.assignmentStatus = AssignmentStatus.ASSIGNED;
        this.updatedBy = updatedBy;
    }

    /** Waiting in a queue for an agent. */
    public void queue(String updatedBy) {
        this.assignmentStatus = AssignmentStatus.QUEUED;
        this.updatedBy = updatedBy;
    }

    public void unassign(String updatedBy) {
        this.assignedAgentId = null;
        this.assignmentStatus = AssignmentStatus.UNASSIGNED;
        this.updatedBy = updatedBy;
    }
}
