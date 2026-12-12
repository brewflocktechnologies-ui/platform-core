package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoundRobinSelectorTest {

    private static final Long INBOX_ID = 3L;

    @Mock
    private InboxRoundRobinService roundRobinService;
    @Mock
    private RateLimiter rateLimiter;

    @InjectMocks
    private RoundRobinSelector selector;

    private static Agent agent(long id) {
        Agent agent = mock(Agent.class);
        lenient().when(agent.getId()).thenReturn(id);
        return agent;
    }

    // ---------- selectNextAgent ----------

    @Test
    void nullOrEmptyListGivesNoAgent() {
        assertThat(selector.selectNextAgent(INBOX_ID, null)).isEmpty();
        assertThat(selector.selectNextAgent(INBOX_ID, List.of())).isEmpty();
        verifyNoInteractions(roundRobinService, rateLimiter);
    }

    @Test
    void singleAgentIsReturnedWhenNotRateLimited() {
        Agent only = agent(1L);
        when(rateLimiter.isRateLimited(1L)).thenReturn(false);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(only))).contains(only);
        verifyNoInteractions(roundRobinService);
    }

    @Test
    void singleAgentIsSkippedWhenRateLimited() {
        Agent only = agent(1L);
        when(rateLimiter.isRateLimited(1L)).thenReturn(true);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(only))).isEmpty();
    }

    @Test
    void picksTheAgentAtTheRoundRobinIndex() {
        Agent a = agent(1L);
        Agent b = agent(2L);
        Agent c = agent(3L);
        when(roundRobinService.calculateAgentIndex(INBOX_ID, 3)).thenReturn(1);
        when(rateLimiter.isRateLimited(2L)).thenReturn(false);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(a, b, c))).contains(b);
    }

    @Test
    void movesToTheNextAgentWhenTheSelectedOneIsRateLimited() {
        Agent a = agent(1L);
        Agent b = agent(2L);
        when(roundRobinService.calculateAgentIndex(INBOX_ID, 2)).thenReturn(0);
        when(rateLimiter.isRateLimited(1L)).thenReturn(true);
        when(rateLimiter.isRateLimited(2L)).thenReturn(false);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(a, b))).contains(b);
    }

    @Test
    void wrapsAroundToTheStartOfTheList() {
        Agent a = agent(1L);
        Agent b = agent(2L);
        Agent c = agent(3L);
        when(roundRobinService.calculateAgentIndex(INBOX_ID, 3)).thenReturn(2);
        when(rateLimiter.isRateLimited(3L)).thenReturn(true);
        when(rateLimiter.isRateLimited(1L)).thenReturn(false);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(a, b, c))).contains(a);
    }

    @Test
    void givesNoAgentWhenEveryAgentIsRateLimited() {
        Agent a = agent(1L);
        Agent b = agent(2L);
        when(roundRobinService.calculateAgentIndex(INBOX_ID, 2)).thenReturn(0);
        when(rateLimiter.isRateLimited(1L)).thenReturn(true);
        when(rateLimiter.isRateLimited(2L)).thenReturn(true);

        assertThat(selector.selectNextAgent(INBOX_ID, List.of(a, b))).isEmpty();
    }

    // ---------- selectLeastBusyAgent ----------

    @Test
    void leastBusyWithNullOrEmptyListGivesNoAgent() {
        assertThat(selector.selectLeastBusyAgent(null)).isEmpty();
        assertThat(selector.selectLeastBusyAgent(List.of())).isEmpty();
    }

    @Test
    void leastBusyPicksTheAgentWithTheMostRemainingAssignments() {
        Agent limited = agent(1L);
        Agent busier = agent(2L);
        Agent freer = agent(3L);
        when(rateLimiter.isRateLimited(1L)).thenReturn(true);
        when(rateLimiter.isRateLimited(2L)).thenReturn(false);
        when(rateLimiter.isRateLimited(3L)).thenReturn(false);
        when(rateLimiter.getRemainingAssignments(2L)).thenReturn(5);
        when(rateLimiter.getRemainingAssignments(3L)).thenReturn(8);

        Optional<Agent> result = selector.selectLeastBusyAgent(List.of(limited, busier, freer));

        assertThat(result).contains(freer);
    }

    @Test
    void leastBusyGivesNoAgentWhenAllAreRateLimited() {
        Agent a = agent(1L);
        Agent b = agent(2L);
        when(rateLimiter.isRateLimited(1L)).thenReturn(true);
        when(rateLimiter.isRateLimited(2L)).thenReturn(true);

        assertThat(selector.selectLeastBusyAgent(List.of(a, b))).isEmpty();
    }
}