package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.domain.Tenant;
import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** What a platform administrator does with tenants. The caller's authority is checked by the web layer. */
@Service
public class TenantRegistry {

    public record Provisioned(Tenant tenant, boolean created) {
    }

    private final TenantTransaction transaction;
    private final TenantStore store;
    private final TenancyTelemetry telemetry;

    TenantRegistry(TenantTransaction transaction, TenantStore store, TenancyTelemetry telemetry) {
        this.transaction = transaction;
        this.store = store;
        this.telemetry = telemetry;
    }

    /**
     * Tenant, settings, first owner, audit and outbox event in one transaction, under the new tenant's own
     * id so that row-level security allows the inserts. The same key and request returns the same tenant.
     */
    public Provisioned provision(UUID actor, String idempotencyKey, String tenantKey, String name, UUID ownerUserId) {
        UUID id = UUID.randomUUID();
        String hash = hash(tenantKey + '\n' + ownerUserId + '\n' + name);
        Provisioned result = transaction.forTenant(id, () -> {
            transaction.useUser(actor);
            if (!store.claim(actor, idempotencyKey, hash, id)) {
                TenantStore.Request earlier = store.request(actor, idempotencyKey);
                if (!earlier.hash().equals(hash)) {
                    throw new DomainException(DomainException.Kind.UNPROCESSABLE,
                            "This Idempotency-Key was used for a different request");
                }
                transaction.useTenant(earlier.resourceId());
                return new Provisioned(require(earlier.resourceId()), false);
            }
            if (!store.activeUser(ownerUserId)) {
                throw new DomainException(DomainException.Kind.UNPROCESSABLE,
                        "The owner must be an active platform user");
            }
            store.insertTenant(id, tenantKey, name, actor);
            UUID membership = store.insertMembership(id, ownerUserId, MemberRole.OWNER, actor);
            store.record(id, actor, "tenant.created", "tenant", id, null);
            store.record(id, actor, "membership.added", "membership", membership, MemberRole.OWNER.name());
            require(id).requireTransition(TenantStatus.ACTIVE);
            store.status(id, TenantStatus.ACTIVE, actor);
            store.record(id, actor, "tenant.activated", "tenant", id, null);
            return new Provisioned(require(id), true);
        });
        if (result.created()) {
            telemetry.tenant("created");
        }
        return result;
    }

    /** One row of the registry: the tenant with its active members and current plan code (null if none). */
    public record TenantSummary(UUID id, String tenantKey, String name, TenantStatus status, java.time.Instant createdAt,
                                long activeMembers, String plan) {
    }

    /** A member with who they are. */
    public record MemberDetail(UUID id, UUID userId, String displayName, String email, MemberRole role,
                               com.brewflock.platformservice.tenancy.internal.domain.MembershipStatus status,
                               java.time.Instant createdAt) {
    }

    /** One entry of a tenant's audit trail. Ids and codes only: the stored details are not returned. */
    public record AuditEntry(UUID id, UUID actorUserId, String action, String resourceType, UUID resourceId,
                             java.time.Instant createdAt) {
    }

    /** Every tenant, newest first; {@code query} matches name or key anywhere, {@code status} is exact or null. */
    public TenantMembers.Page<TenantSummary> list(String query, TenantStatus status, int page, int size) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String code = status == null ? null : status.name();
        return transaction.forPlatformAdmin(() -> new TenantMembers.Page<>(
                store.summaries(like, code, size, (long) page * size), page, size, store.summaryCount(like, code)));
    }

    /** Members of any tenant with name and e-mail, for a platform administrator who is not one of them. */
    public TenantMembers.Page<MemberDetail> members(UUID tenantId, int page, int size) {
        return transaction.forTenant(tenantId, () -> {
            require(tenantId);
            return new TenantMembers.Page<>(store.memberDetails(tenantId, size, (long) page * size), page, size,
                    store.membershipCount(tenantId));
        });
    }

    public TenantMembers.Page<AuditEntry> audit(UUID tenantId, int page, int size) {
        return transaction.forTenant(tenantId, () -> {
            require(tenantId);
            return new TenantMembers.Page<>(store.audit(tenantId, size, (long) page * size), page, size,
                    store.auditCount(tenantId));
        });
    }

    public Tenant get(UUID id) {
        return transaction.forTenant(id, () -> require(id));
    }

    public Tenant rename(UUID actor, UUID id, String name) {
        return transaction.forTenant(id, () -> {
            lock(id);
            store.rename(id, name, actor);
            store.record(id, actor, "tenant.updated", "tenant", id, null);
            return require(id);
        });
    }

    public Tenant suspend(UUID actor, UUID id) {
        return move(actor, id, TenantStatus.SUSPENDED, "tenant.suspended");
    }

    public Tenant activate(UUID actor, UUID id) {
        return move(actor, id, TenantStatus.ACTIVE, "tenant.activated");
    }

    // Asking for the state it already has changes and records nothing
    private Tenant move(UUID actor, UUID id, TenantStatus next, String action) {
        return transaction.forTenant(id, () -> {
            Tenant tenant = lock(id);
            if (tenant.status() == next) {
                return tenant;
            }
            tenant.requireTransition(next);
            store.status(id, next, actor);
            store.bumpSecurityVersion(id);
            store.record(id, actor, action, "tenant", id, null);
            telemetry.tenant(action.substring("tenant.".length()));
            return require(id);
        });
    }

    private Tenant require(UUID id) {
        return store.tenant(id).orElseThrow(TenantRegistry::unknown);
    }

    private Tenant lock(UUID id) {
        return store.lockTenant(id).orElseThrow(TenantRegistry::unknown);
    }

    private static DomainException unknown() {
        return new DomainException(DomainException.Kind.NOT_FOUND, "No such tenant");
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
