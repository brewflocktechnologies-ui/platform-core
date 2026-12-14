package com.brewflock.platformservice.tenancy;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;
import java.util.function.Function;

/**
 * The only way to work inside a tenant. The work runs in one transaction with PostgreSQL's tenant setting
 * applied, and only for an active member of an active tenant who holds the permission.
 */
public interface TenantAccess {

    <T> T read(Jwt token, UUID tenantId, String permission, Function<TenantContext, T> work);

    /** As {@link #read}, with the tenant row locked first so changes within one tenant run one at a time. */
    <T> T change(Jwt token, UUID tenantId, String permission, Function<TenantContext, T> work);
}
