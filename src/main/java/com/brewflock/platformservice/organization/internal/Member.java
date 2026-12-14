package com.brewflock.platformservice.organization.internal;

import java.time.Instant;
import java.util.UUID;

record Member(UUID id, UUID userId, Role role, boolean active, Instant createdAt) {
}
