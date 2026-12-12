package com.brewflock.platformservice.allocation;

import java.util.UUID;

/** An agent as returned by the API. */
public record AgentView(UUID id, UUID userId, Availability availability, int activeCount, int maxActive) {
    static AgentView of(AgentProfile agent) {
        return new AgentView(agent.getId(), agent.getUserId(), agent.getAvailability(),
                agent.getActiveCount(), agent.getMaxActive());
    }
}
