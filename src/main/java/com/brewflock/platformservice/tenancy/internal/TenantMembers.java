package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantContext;
import com.brewflock.platformservice.tenancy.TenantMembershipRevoked;
import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.domain.Membership;
import com.brewflock.platformservice.tenancy.internal.domain.MembershipStatus;
import com.brewflock.platformservice.tenancy.internal.domain.Tenant;
import com.brewflock.platformservice.problem.DomainException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** What members do within their own tenant. Every method goes through TenantAccess. */
@Service
public class TenantMembers {


    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    private final TenantAccess access;
    private final TenantStore store;
    private final TenancyTelemetry telemetry;
    private final ApplicationEventPublisher events;

    TenantMembers(TenantAccess access, TenantStore store, TenancyTelemetry telemetry, ApplicationEventPublisher events) {
        this.events = events;
        this.access = access;
        this.store = store;
        this.telemetry = telemetry;
    }

    public Tenant current(Jwt token, UUID tenantId) {
        return access.read(token, tenantId, Permissions.TENANT_READ, context -> store.tenant(tenantId).orElseThrow());
    }

    public Tenant rename(Jwt token, UUID tenantId, String name) {
        return access.change(token, tenantId, Permissions.TENANT_MANAGE, context -> {
            store.rename(tenantId, name, context.userId());
            store.record(tenantId, context.userId(), "tenant.updated", "tenant", tenantId, null);
            return store.tenant(tenantId).orElseThrow();
        });
    }

    /** A person as the platform knows them. */
    public record Person(UUID id, String displayName, String email) {
    }

    /** A membership with who the member is. */
    public record Listed(Membership membership, String displayName, String email) {
    }

    public Page<Listed> list(Jwt token, UUID tenantId, int page, int size) {
        return access.read(token, tenantId, Permissions.MEMBER_MANAGE, context -> {
            var memberships = store.memberships(tenantId, size, (long) page * size);
            var people = store.people(memberships.stream().map(Membership::userId).toList());
            return new Page<>(memberships.stream().map(m -> {
                var person = people.get(m.userId());
                return new Listed(m, person == null ? null : person.displayName(), person == null ? null : person.email());
            }).toList(), page, size, store.membershipCount(tenantId));
        });
    }

    /**
     * Finds a user by their whole e-mail address so a manager can add them. Only for those who may add members;
     * a partial address finds nothing, so the directory cannot be browsed.
     */
    public java.util.Optional<Person> lookup(Jwt token, UUID tenantId, String email) {
        return access.read(token, tenantId, Permissions.MEMBER_MANAGE, context -> store.activeUserByEmail(email.strip()));
    }

    /** Adding a member again with the same role changes nothing; a revoked member is brought back. */
    public Membership add(Jwt token, UUID tenantId, UUID userId, MemberRole role) {
        return access.change(token, tenantId, Permissions.MEMBER_MANAGE, context -> {
            requireOwnerRight(context, role == MemberRole.OWNER);
            var existing = store.membershipOf(tenantId, userId);
            if (existing.filter(Membership::active).isPresent()) {
                if (existing.get().role() != role) {
                    throw new DomainException(DomainException.Kind.CONFLICT, "This user is already a member");
                }
                return existing.get();
            }
            if (!store.activeUser(userId)) {
                throw new DomainException(DomainException.Kind.UNPROCESSABLE, "A member must be an active platform user");
            }
            UUID id;
            if (existing.isPresent()) {
                id = existing.get().id();
                requireOwnerRight(context, existing.get().owner());
                store.updateMembership(tenantId, id, role, MembershipStatus.ACTIVE, context.userId());
            } else {
                id = store.insertMembership(tenantId, userId, role, context.userId());
            }
            return changed(context, id, "added", role);
        });
    }

    public Membership changeRole(Jwt token, UUID tenantId, UUID membershipId, MemberRole role) {
        return access.change(token, tenantId, Permissions.MEMBER_MANAGE, context -> {
            Membership member = require(tenantId, membershipId);
            requireOwnerRight(context, member.owner() || role == MemberRole.OWNER);
            if (!member.active()) {
                throw new DomainException(DomainException.Kind.CONFLICT, "The membership is not active");
            }
            if (member.role() == role) {
                return member;
            }
            member.requireAnotherOwner(store.otherActiveOwners(tenantId, membershipId));
            store.updateMembership(tenantId, membershipId, role, MembershipStatus.ACTIVE, context.userId());
            return changed(context, membershipId, "role_changed", role);
        });
    }

    public Membership revoke(Jwt token, UUID tenantId, UUID membershipId) {
        return access.change(token, tenantId, Permissions.MEMBER_MANAGE, context -> {
            Membership member = require(tenantId, membershipId);
            requireOwnerRight(context, member.owner());
            if (member.status() == MembershipStatus.REVOKED) {
                return member;
            }
            member.requireAnotherOwner(store.otherActiveOwners(tenantId, membershipId));
            store.updateMembership(tenantId, membershipId, member.role(), MembershipStatus.REVOKED, context.userId());
            // Other modules remove what hangs below this membership, in this transaction
            events.publishEvent(new TenantMembershipRevoked(tenantId, member.userId(), context.userId()));
            return changed(context, membershipId, "revoked", member.role());
        });
    }

    private Membership require(UUID tenantId, UUID membershipId) {
        return store.membership(tenantId, membershipId).orElseThrow(
                () -> new DomainException(DomainException.Kind.NOT_FOUND, "No such membership"));
    }

    // Only someone who may manage the tenant (an owner) makes, changes or removes owners
    private static void requireOwnerRight(TenantContext context, boolean concernsOwner) {
        if (concernsOwner && !context.may(Permissions.TENANT_MANAGE)) {
            throw new DomainException(DomainException.Kind.DENIED, "Only an owner manages owners");
        }
    }

    private Membership changed(TenantContext context, UUID id, String action, MemberRole role) {
        store.bumpSecurityVersion(context.tenantId());
        store.record(context.tenantId(), context.userId(), "membership." + action, "membership", id, role.name());
        telemetry.membership(action);
        return require(context.tenantId(), id);
    }
}
