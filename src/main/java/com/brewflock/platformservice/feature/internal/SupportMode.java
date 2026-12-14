package com.brewflock.platformservice.feature.internal;

import com.brewflock.platformservice.entitlement.Capability;

import java.util.List;

/** How a tenant answers its customers. There is no chat or AI runtime yet: this is configuration only. */
enum SupportMode {
    HUMAN_ONLY(List.of(Capability.HUMAN_CHAT)),
    AI_ONLY(List.of(Capability.AI_CHAT)),
    AI_FIRST(List.of(Capability.AI_CHAT, Capability.AI_HANDOFF, Capability.HUMAN_CHAT));

    private final List<Capability> required;

    SupportMode(List<Capability> required) {
        this.required = required;
    }

    List<Capability> required() {
        return required;
    }
}
