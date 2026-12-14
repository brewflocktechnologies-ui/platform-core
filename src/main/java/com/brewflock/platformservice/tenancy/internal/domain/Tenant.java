package com.brewflock.platformservice.tenancy.internal.domain;

import com.brewflock.platformservice.problem.DomainException;

import java.time.Instant;
import java.util.UUID;

public record Tenant(UUID id, String tenantKey, String name, TenantStatus status,
                     Instant createdAt, Instant updatedAt) {

    public void requireTransition(TenantStatus next) {
        if (!status.canBecome(next)) {
            throw new DomainException(DomainException.Kind.CONFLICT,
                    "A " + status + " tenant cannot become " + next);
        }
    }
}
