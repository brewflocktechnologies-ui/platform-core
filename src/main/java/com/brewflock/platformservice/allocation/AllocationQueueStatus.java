package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

/**
 * @param unassignedConversations the first conversations waiting for an agent (capped)
 * @param queueLength             how many are waiting in total
 */
public record AllocationQueueStatus(@JsonProperty("inbox_id") UUID inboxId,
                                    @JsonProperty("available_agents") List<AgentView> availableAgents,
                                    @JsonProperty("unassigned_conversations") List<ConversationView> unassignedConversations,
                                    @JsonProperty("queue_length") long queueLength) {
}
