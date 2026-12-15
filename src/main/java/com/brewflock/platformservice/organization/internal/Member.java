package com.brewflock.platformservice.organization.internal;

import java.time.Instant;
import java.util.UUID;

/** {@code displayName} and {@code email} are the person's, as far as the platform knows them (null when unknown). */
record Member(UUID id, UUID userId, Role role, boolean active, Instant createdAt, String displayName, String email) {
}
