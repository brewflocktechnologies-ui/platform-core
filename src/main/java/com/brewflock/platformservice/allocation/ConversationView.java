package com.brewflock.platformservice.allocation;

import java.time.Instant;
import java.util.UUID;

/** A conversation as returned by the API. */
public record ConversationView(UUID id, UUID inboxId, ConversationStatus status, AssignmentStatus assignmentStatus,
                               UUID assignedAgentId, int priority, Instant createdAt) {
    static ConversationView of(ChatConversation conversation) {
        return new ConversationView(conversation.getId(), conversation.getInboxId(), conversation.getStatus(),
                conversation.getAssignmentStatus(), conversation.getAssignedAgentId(), conversation.getPriority(),
                conversation.getCreatedAt());
    }
}
