package com.brewflock.platformservice.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import org.hibernate.Length;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.OptimisticLockType;
import org.hibernate.annotations.OptimisticLocking;
import org.hibernate.annotations.UuidGenerator;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * platform.chat_conversation_assignment: one row per period a conversation spent with an agent.
 * A unique index allows at most one row with ended_at IS NULL per conversation.
 *
 * The table has no version column, so updates are guarded by the old values of the changed columns
 * (versionless optimistic locking): ending a row that someone else already ended fails instead of
 * overwriting it.
 */
@Entity
@Table(name = "chat_conversation_assignment")
@DynamicUpdate
@OptimisticLocking(type = OptimisticLockType.DIRTY)
public class ConversationAssignment {
    @Id
    // Version 7 ids are time-ordered, so new rows land next to each other in the primary key index
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, updatable = false)
    private UUID conversationId;

    @Column(nullable = false, updatable = false)
    private UUID agentId;

    @Column(nullable = false, updatable = false)
    private Instant assignedAt;

    private Instant endedAt;

    // Column type is text
    @Column(length = Length.LONG32)
    private String reason;

    @Column(nullable = false, updatable = false)
    private String createdBy;

    @Column(nullable = false)
    private String updatedBy;

    protected ConversationAssignment() {
        // Required by JPA
    }

    public ConversationAssignment(UUID tenantId, UUID conversationId, UUID agentId, Instant assignedAt, String actor) {
        this.tenantId = tenantId;
        this.conversationId = conversationId;
        this.agentId = agentId;
        this.assignedAt = assignedAt;
        this.createdBy = actor;
        this.updatedBy = actor;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getConversationId() { return conversationId; }
    public UUID getAgentId() { return agentId; }
    public Instant getAssignedAt() { return assignedAt; }
    public Instant getEndedAt() { return endedAt; }
    public String getReason() { return reason; }
    public String getCreatedBy() { return createdBy; }
    public String getUpdatedBy() { return updatedBy; }

    public void end(Instant endedAt, String reason, String updatedBy) {
        this.endedAt = endedAt;
        this.reason = reason;
        this.updatedBy = updatedBy;
    }
}
