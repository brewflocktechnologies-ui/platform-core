package com.brewflock.platformservice.organization.internal;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

/** What the API returns. */
final class Responses {

    record OrganizationResponse(UUID id, String name, Status status, Instant createdAt) {
        static OrganizationResponse of(Unit u) {
            return new OrganizationResponse(u.id(), u.name(), u.status(), u.createdAt());
        }
    }

    record WorkspaceResponse(UUID id, UUID organizationId, String name, Status status, Instant createdAt) {
        static WorkspaceResponse of(Unit u) {
            return new WorkspaceResponse(u.id(), u.organizationId(), u.name(), u.status(), u.createdAt());
        }
    }

    record MemberResponse(UUID id, UUID userId, String displayName, String email, Role role, String status,
                          Instant createdAt) {
        static MemberResponse of(Member m) {
            return new MemberResponse(m.id(), m.userId(), m.displayName(), m.email(), m.role(),
                    m.active() ? "ACTIVE" : "REVOKED", m.createdAt());
        }
    }

    static <S, T> Page<T> page(Page<S> page, Function<S, T> map) {
        return new Page<>(page.items().stream().map(map).toList(), page.page(), page.size(), page.total());
    }

    private Responses() {
    }
}
