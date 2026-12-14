package com.brewflock.platformservice.identity.internal;

import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;

import java.util.UUID;

/** Hibernate creates UUID[] for uuid ids at startup; without this the native binary fails to start. */
@Configuration
@ImportRuntimeHints(IdentityHints.class)
class IdentityHints implements RuntimeHintsRegistrar {

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        hints.reflection().registerType(UUID[].class);
    }
}
