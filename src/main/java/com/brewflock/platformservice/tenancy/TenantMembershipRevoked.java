package com.brewflock.platformservice.tenancy;

import java.util.UUID;

/** Published in the revoking transaction: whatever hangs below the membership must go in the same one. */
public record TenantMembershipRevoked(UUID tenantId, UUID userId, UUID actorUserId) {
}
