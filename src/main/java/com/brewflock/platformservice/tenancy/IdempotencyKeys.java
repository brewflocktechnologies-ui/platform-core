package com.brewflock.platformservice.tenancy;

import java.util.Optional;
import java.util.UUID;

/** Makes a create request safe to repeat. Call inside the creating transaction, before creating. */
public interface IdempotencyKeys {

    /**
     * Claims the key for {@code resourceId}. Returns what an earlier, identical request created, or empty when
     * this is the first. Refuses a key already used for a different request.
     */
    Optional<UUID> claim(UUID userId, String key, String request, UUID resourceId);
}
