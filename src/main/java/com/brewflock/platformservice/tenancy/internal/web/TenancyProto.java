package com.brewflock.platformservice.tenancy.internal.web;

import com.brewflock.contracts.tenancy.v1.Membership;
import com.brewflock.contracts.tenancy.v1.MembershipStatus;
import com.brewflock.contracts.tenancy.v1.Tenant;
import com.brewflock.contracts.tenancy.v1.TenantRole;
import com.brewflock.contracts.tenancy.v1.TenantStatus;
import com.brewflock.platformservice.grpc.GrpcRequests;
import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import io.grpc.Status;

import java.time.Instant;
import java.util.UUID;

/** What both tenancy adapters put on the wire. */
final class TenancyProto {

    static Tenant tenant(com.brewflock.platformservice.tenancy.internal.domain.Tenant tenant) {
        return Tenant.newBuilder()
                .setId(tenant.id().toString())
                .setTenantKey(tenant.tenantKey())
                .setName(tenant.name())
                .setStatus(TenantStatus.valueOf("TENANT_STATUS_" + tenant.status().name()))
                .setCreateTime(GrpcRequests.timestamp(tenant.createdAt()))
                .setUpdateTime(GrpcRequests.timestamp(tenant.updatedAt()))
                .build();
    }

    static Membership membership(UUID id, UUID userId, String displayName, String email, MemberRole role,
                                 com.brewflock.platformservice.tenancy.internal.domain.MembershipStatus status,
                                 Instant createdAt, Instant revokedAt) {
        var item = Membership.newBuilder()
                .setId(id.toString())
                .setUserId(userId.toString())
                .setRole(TenantRole.valueOf("TENANT_ROLE_" + role.name()))
                .setStatus(MembershipStatus.valueOf("MEMBERSHIP_STATUS_" + status.name()))
                .setCreateTime(GrpcRequests.timestamp(createdAt));
        if (displayName != null) {
            item.setDisplayName(displayName);
        }
        if (email != null) {
            item.setEmail(email);
        }
        if (revokedAt != null) {
            item.setRevokeTime(GrpcRequests.timestamp(revokedAt));
        }
        return item.build();
    }

    static Membership membership(com.brewflock.platformservice.tenancy.internal.domain.Membership m) {
        return membership(m.id(), m.userId(), null, null, m.role(), m.status(), m.createdAt(), m.revokedAt());
    }

    /** UNSPECIFIED is null, for the record's {@code @NotNull} to refuse. */
    static MemberRole role(TenantRole role) {
        return switch (role) {
            case TENANT_ROLE_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "role is not known");
            default -> MemberRole.valueOf(role.name().substring("TENANT_ROLE_".length()));
        };
    }

    private TenancyProto() {
    }
}
