package com.brewflock.platformservice.allocation;

import java.util.UUID;

/**
 * Published inside the transaction, before it commits, when a conversation is taken away from an
 * agent. Listeners must use {@code @TransactionalEventListener}; see {@link ConversationAssignedEvent}.
 */
public record ConversationUnassignedEvent(UUID tenantId, UUID conversationId, UUID agentId) {
}
