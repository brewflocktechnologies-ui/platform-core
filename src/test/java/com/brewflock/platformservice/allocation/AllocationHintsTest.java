package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AllocationHintsTest {

    // Hibernate creates UUID[] while building its entity loaders; a native image without this cannot start
    @Test
    void registersTheArrayTypeHibernateNeedsToStart() {
        RuntimeHints hints = new RuntimeHints();

        new AllocationHints().registerHints(hints, getClass().getClassLoader());

        assertThat(RuntimeHintsPredicates.reflection().onType(UUID[].class).test(hints)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(classes = {
            AllocationController.ErrorResponse.class,
            AllocationController.StatusUpdateResponse.class,
            AllocationController.UnassignResponse.class,
            AllocationController.AvailableAgentsResponse.class
    })
    void registersReflectionHintsForNestedControllerTypes(Class<?> type) {
        RuntimeHints hints = new RuntimeHints();

        new AllocationHints().registerHints(hints, getClass().getClassLoader());

        assertThat(RuntimeHintsPredicates.reflection().onType(type).test(hints)).isTrue();
    }
}
