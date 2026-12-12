package com.brewflock.platformservice.allocation;

/** Values allowed by the CHECK constraint on platform.chat_conversation.status. */
public enum ConversationStatus {
    OPEN, PENDING, RESOLVED, CLOSED
}
