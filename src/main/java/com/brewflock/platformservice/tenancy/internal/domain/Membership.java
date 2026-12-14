package com.brewflock.platformservice.tenancy.internal.domain;

import com.brewflock.platformservice.problem.DomainException;

import java.time.Instant;
import java.util.UUID;

public record Membership(UUID id, UUID userId, MemberRole role, MembershipStatus status,
                         Instant createdAt, Instant revokedAt) {

    public boolean active() {
        return status == MembershipStatus.ACTIVE;
    }

    public boolean owner() {
        return role == MemberRole.OWNER;
    }

    /** Call before taking ownership away from this member. */
    public void requireAnotherOwner(long otherActiveOwners) {
        if (active() && owner() && otherActiveOwners == 0) {
            throw new DomainException(DomainException.Kind.CONFLICT, "A tenant keeps at least one owner");
        }
    }
}
