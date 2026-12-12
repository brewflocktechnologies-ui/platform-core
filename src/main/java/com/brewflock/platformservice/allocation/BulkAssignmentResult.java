package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

public record BulkAssignmentResult(@JsonProperty("assigned_count") int assignedCount,
                                   @JsonProperty("total_conversations") int totalConversations,
                                   String message) {
}
