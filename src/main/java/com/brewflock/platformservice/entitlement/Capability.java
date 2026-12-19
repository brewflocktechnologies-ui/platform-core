package com.brewflock.platformservice.entitlement;

import java.util.Optional;

/** The codes of platform.capability. */
public enum Capability {
    HUMAN_CHAT, AI_CHAT, AI_HANDOFF, AUDIT_EXPORT, SAML, DESIGN_STUDIO;

    /** Empty for a code the application does not know: callers treat that as not allowed. */
    public static Optional<Capability> of(String code) {
        for (Capability capability : values()) {
            if (capability.name().equals(code)) {
                return Optional.of(capability);
            }
        }
        return Optional.empty();
    }
}
