package com.brewflock.platformservice.allocation;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Selects the next available agent using round-robin strategy.
 */
@Service
public class RoundRobinSelector {
    private final InboxRoundRobinService roundRobinService;
    private final RateLimiter rateLimiter;

    public RoundRobinSelector(InboxRoundRobinService roundRobinService, RateLimiter rateLimiter) {
        this.roundRobinService = roundRobinService;
        this.rateLimiter = rateLimiter;
    }

    /**
     * Select next available agent from a list using round-robin with rate limit checks
     */
    public Optional<Agent> selectNextAgent(Long inboxId, List<Agent> availableAgents) {
        if (availableAgents == null || availableAgents.isEmpty()) {
            return Optional.empty();
        }

        // If only one agent, return if not rate limited
        if (availableAgents.size() == 1) {
            Agent agent = availableAgents.get(0);
            if (!rateLimiter.isRateLimited(agent.getId())) {
                return Optional.of(agent);
            }
            return Optional.empty();
        }

        // For multiple agents, try round-robin selection
        int agentIndex = roundRobinService.calculateAgentIndex(inboxId, availableAgents.size());
        
        // Try the selected agent first
        Agent selectedAgent = availableAgents.get(agentIndex);
        if (!rateLimiter.isRateLimited(selectedAgent.getId())) {
            return Optional.of(selectedAgent);
        }

        // If rate limited, try other agents in circular fashion
        for (int i = 1; i < availableAgents.size(); i++) {
            int nextIndex = (agentIndex + i) % availableAgents.size();
            Agent alternateAgent = availableAgents.get(nextIndex);
            if (!rateLimiter.isRateLimited(alternateAgent.getId())) {
                return Optional.of(alternateAgent);
            }
        }

        // All agents are rate limited
        return Optional.empty();
    }

    /**
     * Select agent with least assignments in current window (load balancing)
     */
    public Optional<Agent> selectLeastBusyAgent(List<Agent> availableAgents) {
        if (availableAgents == null || availableAgents.isEmpty()) {
            return Optional.empty();
        }

        return availableAgents.stream()
            .filter(agent -> !rateLimiter.isRateLimited(agent.getId()))
            .min((a1, a2) -> {
                int remaining1 = rateLimiter.getRemainingAssignments(a1.getId());
                int remaining2 = rateLimiter.getRemainingAssignments(a2.getId());
                return Integer.compare(remaining2, remaining1); // Higher remaining = less busy
            });
    }
}
