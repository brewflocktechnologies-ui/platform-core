package com.brewflock.platformservice.allocation;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.util.UUID;

/** platform.chat_inbox_agent: which agents serve which inbox. Read-only here. */
@Entity
@Table(name = "chat_inbox_agent")
@Immutable
public class InboxAgent {
    @Id
    private UUID id;
    private UUID tenantId;
    private UUID inboxId;
    private UUID agentId;

    protected InboxAgent() {
        // Required by JPA
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getInboxId() { return inboxId; }
    public UUID getAgentId() { return agentId; }
}
