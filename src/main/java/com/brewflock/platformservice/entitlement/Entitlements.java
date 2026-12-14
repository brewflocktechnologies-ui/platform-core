package com.brewflock.platformservice.entitlement;

import java.util.Set;

/**
 * @param current whether the subscription grants anything now; if not, {@code capabilities} is empty
 */
public record Entitlements(String plan, String status, boolean current, Set<Capability> capabilities) {

    public Entitlements {
        capabilities = Set.copyOf(capabilities);
    }

    public boolean includes(Capability capability) {
        return capabilities.contains(capability);
    }
}
