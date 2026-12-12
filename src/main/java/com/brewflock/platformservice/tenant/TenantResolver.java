package com.brewflock.platformservice.tenant;

import jakarta.servlet.http.HttpServletRequest;

import java.util.UUID;

/**
 * Decides which tenant a request acts on. The only place that knows where the tenant comes from,
 * so moving from a header to a token claim means replacing one implementation.
 */
public interface TenantResolver {

    /**
     * @return the id of the active tenant the request belongs to
     * @throws TenantRequiredException if the request does not identify a tenant
     * @throws TenantNotAllowedException if the tenant is unknown or not active
     */
    UUID resolve(HttpServletRequest request);
}
