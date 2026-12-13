package com.brewflock.platformservice.allocation;

import java.time.Instant;
import java.util.UUID;

/** When an agent was last given a conversation. */
record LastAssignment(UUID agentId, Instant assignedAt) {
}
