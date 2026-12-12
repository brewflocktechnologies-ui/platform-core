package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateLimiterTest {

    private static final Long AGENT_ID = 7L;

    @Mock
    private AgentAssignmentRepository assignmentRepository;

    private RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = new RateLimiter(assignmentRepository);
    }

    private void stubCount(long count) {
        when(assignmentRepository.countAssignmentsInTimeWindow(
                eq(AGENT_ID), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(count);
    }

    @Test
    void isRateLimited_returnsFalse_whenBelowLimit() {
        stubCount(4);
        assertFalse(rateLimiter.isRateLimited(AGENT_ID));
    }

    @Test
    void isRateLimited_returnsFalse_whenNoAssignments() {
        stubCount(0);
        assertFalse(rateLimiter.isRateLimited(AGENT_ID));
    }

    @Test
    void isRateLimited_returnsTrue_whenAtLimit() {
        stubCount(5);
        assertTrue(rateLimiter.isRateLimited(AGENT_ID));
    }

    @Test
    void isRateLimited_returnsTrue_whenOverLimit() {
        stubCount(9);
        assertTrue(rateLimiter.isRateLimited(AGENT_ID));
    }

    @Test
    void getRemainingAssignments_returnsDifference_whenBelowLimit() {
        stubCount(3);
        assertEquals(2, rateLimiter.getRemainingAssignments(AGENT_ID));
    }

    @Test
    void getRemainingAssignments_returnsFive_whenNoAssignments() {
        stubCount(0);
        assertEquals(5, rateLimiter.getRemainingAssignments(AGENT_ID));
    }

    @Test
    void getRemainingAssignments_returnsZero_whenAtLimit() {
        stubCount(5);
        assertEquals(0, rateLimiter.getRemainingAssignments(AGENT_ID));
    }

    @Test
    void getRemainingAssignments_neverNegative_whenOverLimit() {
        stubCount(12);
        assertEquals(0, rateLimiter.getRemainingAssignments(AGENT_ID));
    }

    @Test
    void isRateLimited_queriesFiveMinuteWindow() {
        stubCount(0);
        LocalDateTime before = LocalDateTime.now();

        rateLimiter.isRateLimited(AGENT_ID);

        org.mockito.ArgumentCaptor<LocalDateTime> from = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        org.mockito.ArgumentCaptor<LocalDateTime> to = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(assignmentRepository).countAssignmentsInTimeWindow(eq(AGENT_ID), from.capture(), to.capture());

        long minutes = java.time.temporal.ChronoUnit.MINUTES.between(from.getValue(), to.getValue());
        assertTrue(minutes >= 4 && minutes <= 5, "window should be ~5 minutes but was " + minutes);
        assertFalse(to.getValue().isBefore(before.minusSeconds(1)));
    }

    @Test
    void recordAssignment_isNoOp() {
        rateLimiter.recordAssignment(AGENT_ID);
        verifyNoInteractions(assignmentRepository);
    }
}