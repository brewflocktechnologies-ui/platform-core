package com.brewflock.platformservice.allocation;

import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

public interface ConversationAssignmentRepository extends Repository<ConversationAssignment, UUID> {
    ConversationAssignment save(ConversationAssignment assignment);

    Optional<ConversationAssignment> findByTenantIdAndConversationIdAndEndedAtIsNull(UUID tenantId, UUID conversationId);
}
