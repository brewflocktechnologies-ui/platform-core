package com.brewflock.platformservice.organization.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.TenantContext;
import com.brewflock.platformservice.tenancy.TenantMembershipRevoked;
import org.springframework.context.event.EventListener;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Memberships of organizations and workspaces, which have the same rules apart from the parent check. */
@Service
class Memberships {

    private final Access access;
    private final OrganizationStore store;
    private final Changes changes;

    Memberships(Access access, OrganizationStore store, Changes changes) {
        this.access = access;
        this.store = store;
        this.changes = changes;
    }

    Page<Member> list(Level level, Jwt token, UUID tenantId, UUID parentId, int page, int size) {
        return access.read(token, tenantId, context -> {
            requireManager(level, context, parentId);
            return new Page<>(store.members(level, tenantId, parentId, size, (long) page * size), page, size,
                    store.memberCount(level, tenantId, parentId));
        });
    }

    /** Adding a member again with the same role changes nothing; a revoked member is brought back. */
    Member add(Level level, Jwt token, UUID tenantId, UUID parentId, UUID userId, Role role) {
        return access.change(token, tenantId, context -> requireManager(level, context, parentId), context -> {
            var existing = store.memberOf(level, tenantId, parentId, userId);
            if (existing.filter(Member::active).isPresent()) {
                if (existing.get().role() != role) {
                    throw new DomainException(DomainException.Kind.CONFLICT, "This user is already a member");
                }
                return existing.get();
            }
            requireOpen(level, tenantId, parentId);
            requireBelongsAbove(level, tenantId, parentId, userId);
            UUID id;
            if (existing.isPresent()) {
                id = existing.get().id();
                store.updateMember(level, tenantId, id, role, true, context.userId());
            } else {
                id = store.insertMember(level, tenantId, parentId, userId, role, context.userId());
            }
            changes.record(context, level.resourceType, "added", id, role);
            return require(level, tenantId, parentId, id);
        });
    }

    Member changeRole(Level level, Jwt token, UUID tenantId, UUID parentId, UUID membershipId, Role role) {
        return access.change(token, tenantId, context -> requireManager(level, context, parentId), context -> {
            Member member = require(level, tenantId, parentId, membershipId);
            requireOpen(level, tenantId, parentId);
            if (!member.active()) {
                throw new DomainException(DomainException.Kind.CONFLICT, "The membership is not active");
            }
            if (member.role() == role) {
                return member;
            }
            store.updateMember(level, tenantId, membershipId, role, true, context.userId());
            changes.record(context, level.resourceType, "role_changed", membershipId, role);
            return require(level, tenantId, parentId, membershipId);
        });
    }

    /** Always possible, also in a suspended or archived place: removing access is never refused for its state. */
    Member revoke(Level level, Jwt token, UUID tenantId, UUID parentId, UUID membershipId) {
        return access.change(token, tenantId, context -> access.require(access.forRemoval(level, context, parentId),
                level == Level.ORGANIZATION ? Permissions.ORGANIZATION_MANAGE : Permissions.WORKSPACE_MEMBERS), context -> {
            Member member = require(level, tenantId, parentId, membershipId);
            if (!member.active()) {
                return member;
            }
            store.updateMember(level, tenantId, membershipId, member.role(), false, context.userId());
            changes.record(context, level.resourceType, "revoked", membershipId, member.role());
            if (level == Level.ORGANIZATION) {
                revokeWorkspaces(tenantId, parentId, member.userId(), context.userId());
            }
            return require(level, tenantId, parentId, membershipId);
        });
    }

    /** A tenant membership ended: everything below it ends in the same transaction. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    void on(TenantMembershipRevoked event) {
        revokeWorkspaces(event.tenantId(), null, event.userId(), event.actorUserId());
        store.revokeOrganizations(event.tenantId(), event.userId(), event.actorUserId()).forEach(id ->
                changes.record(event.tenantId(), event.actorUserId(), Level.ORGANIZATION.resourceType, "revoked", id,
                        null));
    }

    private void revokeWorkspaces(UUID tenantId, UUID organizationId, UUID userId, UUID actor) {
        store.revokeWorkspaces(tenantId, organizationId, userId, actor).forEach(id ->
                changes.record(tenantId, actor, Level.WORKSPACE.resourceType, "revoked", id, null));
    }

    private void requireManager(Level level, TenantContext context, UUID parentId) {
        if (level == Level.ORGANIZATION) {
            access.require(access.onOrganization(context, access.organization(context.tenantId(), parentId)),
                    Permissions.ORGANIZATION_MANAGE);
        } else {
            access.require(access.onWorkspace(context, access.workspace(context.tenantId(), parentId)),
                    Permissions.WORKSPACE_MEMBERS);
        }
    }

    private void requireOpen(Level level, UUID tenantId, UUID parentId) {
        if (level == Level.ORGANIZATION) {
            Organizations.requireActive(access.organization(tenantId, parentId));
        } else {
            Unit workspace = access.workspace(tenantId, parentId);
            Organizations.requireActive(workspace);
            Organizations.requireActive(access.organization(tenantId, workspace.organizationId()));
        }
    }

    // A member of the organization must belong to the tenant; of a workspace, to its organization
    private void requireBelongsAbove(Level level, UUID tenantId, UUID parentId, UUID userId) {
        boolean belongs = store.activeTenantMember(tenantId, userId) && (level == Level.ORGANIZATION
                || store.memberOf(Level.ORGANIZATION, tenantId,
                access.workspace(tenantId, parentId).organizationId(), userId).filter(Member::active).isPresent());
        if (!belongs) {
            throw new DomainException(DomainException.Kind.UNPROCESSABLE, level == Level.ORGANIZATION
                    ? "A member of an organization must be an active member of the tenant"
                    : "A member of a workspace must be an active member of its organization");
        }
    }

    private Member require(Level level, UUID tenantId, UUID parentId, UUID membershipId) {
        return store.member(level, tenantId, parentId, membershipId).orElseThrow(
                () -> new DomainException(DomainException.Kind.NOT_FOUND, "No such membership"));
    }
}
