package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AllocationExceptionTest {

    @Test
    void keepsTheMessage() {
        AllocationException ex = new AllocationException("no capacity");

        assertThat(ex).hasMessage("no capacity").hasNoCause();
    }

    @Test
    void keepsTheMessageAndTheCause() {
        IllegalStateException cause = new IllegalStateException("db down");

        AllocationException ex = new AllocationException("assignment failed", cause);

        assertThat(ex).hasMessage("assignment failed").hasCause(cause);
    }

    @Test
    void isAnUncheckedException() {
        assertThat(new AllocationException("x")).isInstanceOf(RuntimeException.class);
    }
}