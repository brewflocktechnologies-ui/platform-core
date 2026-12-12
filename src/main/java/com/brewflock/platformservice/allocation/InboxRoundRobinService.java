package com.brewflock.platformservice.allocation;

import org.springframework.stereotype.Service;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory round-robin queue per inbox (replaces Redis).
 * Tracks the index of the last assigned agent for fair distribution.
 */
@Service
public class InboxRoundRobinService {
    private final ConcurrentHashMap<Long, AtomicLong> roundRobinCounters = new ConcurrentHashMap<>();

    /**
     * Get and increment the round-robin index for an inbox
     */
    public long getAndIncrementIndex(Long inboxId) {
        return roundRobinCounters
                .computeIfAbsent(inboxId, k -> new AtomicLong(0))
                .getAndIncrement();
    }

    /**
     * Get current round-robin index without incrementing
     */
    public long getCurrentIndex(Long inboxId) {
        AtomicLong counter = roundRobinCounters.get(inboxId);
        return counter != null ? counter.get() : 0;
    }

    /**
     * Reset round-robin index for an inbox
     */
    public void resetIndex(Long inboxId) {
        roundRobinCounters.remove(inboxId);
    }

    /**
     * Calculate agent index based on round-robin
     * Returns the index in the agent list to use
     */
    public int calculateAgentIndex(Long inboxId, int agentListSize) {
        if (agentListSize == 0) {
            return -1;
        }
        long index = getAndIncrementIndex(inboxId);
        return (int) (index % agentListSize);
    }
}
