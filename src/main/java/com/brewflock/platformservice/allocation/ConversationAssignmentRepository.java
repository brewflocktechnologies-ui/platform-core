package com.brewflock.platformservice.allocation;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationAssignmentRepository extends Repository<ConversationAssignment, UUID> {
    ConversationAssignment save(ConversationAssignment assignment);

    Optional<ConversationAssignment> findByTenantIdAndConversationIdAndEndedAtIsNull(UUID tenantId, UUID conversationId);

    @Query("""
            select new com.brewflock.platformservice.allocation.LastAssignment(a.agentId, max(a.assignedAt))
            from ConversationAssignment a where a.tenantId = :tenantId and a.agentId in :agentIds
            group by a.agentId""")
    List<LastAssignment> lastAssignments(@Param("tenantId") UUID tenantId, @Param("agentIds") List<UUID> agentIds);
}
