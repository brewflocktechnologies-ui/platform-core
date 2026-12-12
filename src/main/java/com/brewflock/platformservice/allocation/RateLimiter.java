package com.brewflock.platformservice.allocation;

import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * In-memory rate limiter for agent assignments (replaces Redis).
 * Max 5 assignments per 5-minute window per agent.
 */
@Service
public class RateLimiter {
    private static final int MAX_ASSIGNMENTS_PER_WINDOW = 5;
    private static final long WINDOW_MINUTES = 5;

    private final AgentAssignmentRepository assignmentRepository;

    public RateLimiter(AgentAssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    /**
     * Check if agent has reached rate limit
     */
    public boolean isRateLimited(Long agentId) {
        LocalDateTime fiveMinutesAgo = LocalDateTime.now().minus(WINDOW_MINUTES, ChronoUnit.MINUTES);
        long assignmentCount = assignmentRepository.countAssignmentsInTimeWindow(
                agentId,
                fiveMinutesAgo,
                LocalDateTime.now()
        );
        return assignmentCount >= MAX_ASSIGNMENTS_PER_WINDOW;
    }

    /**
     * Get remaining assignments available in the current window
     */
    public int getRemainingAssignments(Long agentId) {
        LocalDateTime fiveMinutesAgo = LocalDateTime.now().minus(WINDOW_MINUTES, ChronoUnit.MINUTES);
        long assignmentCount = assignmentRepository.countAssignmentsInTimeWindow(
                agentId,
                fiveMinutesAgo,
                LocalDateTime.now()
        );
        return Math.max(0, (int) (MAX_ASSIGNMENTS_PER_WINDOW - assignmentCount));
    }

    /**
     * Record an assignment for rate limit tracking
     * (In-memory version doesn't need explicit tracking as DB query is used)
     */
    public void recordAssignment(Long agentId) {
        // No-op: DB tracks assignments, rate limit checked via query
    }
}
