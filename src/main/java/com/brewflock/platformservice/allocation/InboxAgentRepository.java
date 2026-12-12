package com.brewflock.platformservice.allocation;

import org.springframework.data.repository.Repository;

import java.util.UUID;

public interface InboxAgentRepository extends Repository<InboxAgent, UUID> {
    boolean existsByTenantIdAndInboxIdAndAgentId(UUID tenantId, UUID inboxId, UUID agentId);
}
