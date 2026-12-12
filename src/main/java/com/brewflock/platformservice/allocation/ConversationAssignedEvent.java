package com.brewflock.platformservice.allocation;

import org.springframework.context.ApplicationEvent;

/**
 * Event published when a conversation is assigned to an agent
 */
public class ConversationAssignedEvent extends ApplicationEvent {
    private final Long conversationId;
    private final Long agentId;
    private final Long inboxId;

    public ConversationAssignedEvent(Object source, Long conversationId, Long agentId, Long inboxId) {
        super(source);
        this.conversationId = conversationId;
        this.agentId = agentId;
        this.inboxId = inboxId;
    }

    public ConversationAssignedEvent(Long conversationId, Long agentId, Long inboxId) {
        super(conversationId);
        this.conversationId = conversationId;
        this.agentId = agentId;
        this.inboxId = inboxId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public Long getAgentId() {
        return agentId;
    }

    public Long getInboxId() {
        return inboxId;
    }
}
