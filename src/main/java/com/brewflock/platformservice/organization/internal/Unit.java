package com.brewflock.platformservice.organization.internal;

import java.time.Instant;
import java.util.UUID;

/** An organization, or a workspace inside one ({@code organizationId} is then set). */
record Unit(UUID id, UUID organizationId, String name, Status status, Instant createdAt) {

    boolean active() {
        return status == Status.ACTIVE;
    }
}
