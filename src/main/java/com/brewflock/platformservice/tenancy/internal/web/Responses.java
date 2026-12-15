package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.platformservice.tenancy.internal.TenantMembers;
import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.domain.Membership;
import com.brewflock.platformservice.tenancy.internal.domain.MembershipStatus;
import com.brewflock.platformservice.tenancy.internal.domain.Tenant;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

/** What the API returns. Domain and database types do not leave the module as they are. */
final class Responses {

    record TenantResponse(UUID id, String tenantKey, String name, TenantStatus status,
                          Instant createdAt, Instant updatedAt) {
        static TenantResponse of(Tenant t) {
            return new TenantResponse(t.id(), t.tenantKey(), t.name(), t.status(), t.createdAt(), t.updatedAt());
        }
    }

    record MembershipResponse(UUID id, UUID userId, String displayName, String email, MemberRole role,
                              MembershipStatus status, Instant createdAt, Instant revokedAt) {
        static MembershipResponse of(Membership m) {
            return new MembershipResponse(m.id(), m.userId(), null, null, m.role(), m.status(), m.createdAt(),
                    m.revokedAt());
        }

        static MembershipResponse of(TenantMembers.Listed l) {
            Membership m = l.membership();
            return new MembershipResponse(m.id(), m.userId(), l.displayName(), l.email(), m.role(), m.status(),
                    m.createdAt(), m.revokedAt());
        }
    }

    record UserResponse(UUID id, String displayName, String email) {
    }

    static <S, T> TenantMembers.Page<T> page(TenantMembers.Page<S> page, Function<S, T> map) {
        return new TenantMembers.Page<>(page.items().stream().map(map).toList(), page.page(), page.size(), page.total());
    }

    private Responses() {
    }
}
