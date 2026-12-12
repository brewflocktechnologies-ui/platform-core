package com.brewflock.platformservice.allocation;

import java.util.UUID;

/**
 * Published inside the assigning transaction, before it commits, when a conversation is given to an
 * agent. The transaction can still roll back (a bulk run rolls back as a whole), so a listener must
 * use {@code @TransactionalEventListener} (after commit), never a plain {@code @EventListener}.
 */
public record ConversationAssignedEvent(UUID tenantId, UUID conversationId, UUID agentId, UUID inboxId) {
}
