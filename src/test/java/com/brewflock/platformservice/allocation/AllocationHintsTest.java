package com.brewflock.platformservice.allocation;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

import static org.assertj.core.api.Assertions.assertThat;

class AllocationHintsTest {

    @ParameterizedTest
    @ValueSource(classes = {
            AllocationController.ErrorResponse.class,
            AllocationController.StatusUpdateResponse.class,
            AllocationController.HeartbeatResponse.class,
            AllocationController.AvailableAgentsResponse.class
    })
    void registersReflectionHintsForNestedControllerTypes(Class<?> type) {
        RuntimeHints hints = new RuntimeHints();

        new AllocationHints().registerHints(hints, getClass().getClassLoader());

        assertThat(RuntimeHintsPredicates.reflection().onType(type).test(hints)).isTrue();
    }
}