package com.brewflock.platformservice.organization.internal;

import com.brewflock.contracts.organization.v1.Member;
import com.brewflock.contracts.organization.v1.MemberStatus;
import com.brewflock.contracts.organization.v1.Organization;
import com.brewflock.contracts.organization.v1.OrganizationStatus;
import com.brewflock.contracts.organization.v1.UnitRole;
import com.brewflock.contracts.organization.v1.Workspace;
import com.brewflock.contracts.organization.v1.WorkspaceStatus;
import com.brewflock.platformservice.grpc.GrpcRequests;
import io.grpc.Status;

/** What both organization adapters put on the wire. */
final class OrganizationProto {

    static Organization organization(Unit unit) {
        return Organization.newBuilder()
                .setId(unit.id().toString())
                .setName(unit.name())
                .setStatus(OrganizationStatus.valueOf("ORGANIZATION_STATUS_" + unit.status().name()))
                .setCreateTime(GrpcRequests.timestamp(unit.createdAt()))
                .build();
    }

    static Workspace workspace(Unit unit) {
        return Workspace.newBuilder()
                .setId(unit.id().toString())
                .setOrganizationId(unit.organizationId().toString())
                .setName(unit.name())
                .setStatus(WorkspaceStatus.valueOf("WORKSPACE_STATUS_" + unit.status().name()))
                .setCreateTime(GrpcRequests.timestamp(unit.createdAt()))
                .build();
    }

    static Member member(com.brewflock.platformservice.organization.internal.Member member) {
        var item = Member.newBuilder()
                .setId(member.id().toString())
                .setUserId(member.userId().toString())
                .setRole(UnitRole.valueOf("UNIT_ROLE_" + member.role().name()))
                .setStatus(member.active() ? MemberStatus.MEMBER_STATUS_ACTIVE : MemberStatus.MEMBER_STATUS_REVOKED)
                .setCreateTime(GrpcRequests.timestamp(member.createdAt()));
        if (member.displayName() != null) {
            item.setDisplayName(member.displayName());
        }
        if (member.email() != null) {
            item.setEmail(member.email());
        }
        return item.build();
    }

    /** UNSPECIFIED is null, for the record's {@code @NotNull} to refuse. */
    static Role role(UnitRole role) {
        return switch (role) {
            case UNIT_ROLE_UNSPECIFIED -> null;
            case UNRECOGNIZED -> throw GrpcRequests.refuse(Status.INVALID_ARGUMENT, "role is not known");
            default -> Role.valueOf(role.name().substring("UNIT_ROLE_".length()));
        };
    }

    private OrganizationProto() {
    }
}
