package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InboxRoundRobinServiceTest {

    private final InboxRoundRobinService service = new InboxRoundRobinService();

    @Test
    void indexStartsAtZeroAndIncrements() {
        assertThat(service.getAndIncrementIndex(1L)).isZero();
        assertThat(service.getAndIncrementIndex(1L)).isEqualTo(1L);
        assertThat(service.getAndIncrementIndex(1L)).isEqualTo(2L);
    }

    @Test
    void eachInboxHasItsOwnCounter() {
        service.getAndIncrementIndex(1L);
        service.getAndIncrementIndex(1L);

        assertThat(service.getAndIncrementIndex(2L)).isZero();
    }

    @Test
    void currentIndexDoesNotIncrement() {
        assertThat(service.getCurrentIndex(1L)).isZero();

        service.getAndIncrementIndex(1L);
        service.getAndIncrementIndex(1L);

        assertThat(service.getCurrentIndex(1L)).isEqualTo(2L);
        assertThat(service.getCurrentIndex(1L)).isEqualTo(2L);
    }

    @Test
    void resetStartsTheCounterAgain() {
        service.getAndIncrementIndex(1L);
        service.getAndIncrementIndex(1L);

        service.resetIndex(1L);

        assertThat(service.getCurrentIndex(1L)).isZero();
        assertThat(service.getAndIncrementIndex(1L)).isZero();
    }

    @Test
    void calculatedIndexWrapsAroundTheListSize() {
        assertThat(service.calculateAgentIndex(1L, 3)).isZero();
        assertThat(service.calculateAgentIndex(1L, 3)).isEqualTo(1);
        assertThat(service.calculateAgentIndex(1L, 3)).isEqualTo(2);
        assertThat(service.calculateAgentIndex(1L, 3)).isZero();
    }

    @Test
    void emptyListGivesMinusOne() {
        assertThat(service.calculateAgentIndex(1L, 0)).isEqualTo(-1);
    }
}