package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

public record AssignmentResult(@JsonProperty("conversation_id") UUID conversationId,
                               @JsonProperty("agent_id") UUID agentId,
                               boolean success,
                               String message) {
}
