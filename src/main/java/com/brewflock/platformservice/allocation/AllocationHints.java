package com.brewflock.platformservice.allocation;

import org.springframework.aot.hint.BindingReflectionHintsRegistrar;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

import java.util.UUID;

public class AllocationHints implements RuntimeHintsRegistrar {

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        BindingReflectionHintsRegistrar registrar = new BindingReflectionHintsRegistrar();
        for (Class<?> type : AllocationController.class.getDeclaredClasses()) {
            registrar.registerReflectionHints(hints.reflection(), type);
        }
        // Hibernate creates an array of the id type for its loaders (all ids here are uuids)
        hints.reflection().registerType(UUID[].class);
    }
}