package com.brewflock.platformservice.allocation;

import org.springframework.context.ApplicationEvent;

/**
 * Event published when a conversation is unassigned from an agent
 */
public class ConversationUnassignedEvent extends ApplicationEvent {
    private final Long conversationId;

    public ConversationUnassignedEvent(Object source, Long conversationId) {
        super(source);
        this.conversationId = conversationId;
    }

    public ConversationUnassignedEvent(Long conversationId) {
        super(conversationId);
        this.conversationId = conversationId;
    }

    public Long getConversationId() {
        return conversationId;
    }
}
