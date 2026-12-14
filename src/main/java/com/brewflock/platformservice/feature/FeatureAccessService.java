package com.brewflock.platformservice.feature;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.UUID;

/**
 * Effective access: an active member of an active tenant, a commercial entitlement, and a rollout switch.
 * It is not authorization: permissions are still checked separately.
 */
public interface FeatureAccessService {

    record TenantFeatures(String plan, String subscriptionStatus, List<CapabilityAccess> capabilities) {
    }

    TenantFeatures of(Jwt token, UUID tenantId);

    /** An unknown code is answered as neither entitled nor allowed. */
    CapabilityAccess of(Jwt token, UUID tenantId, String capabilityCode);
}
