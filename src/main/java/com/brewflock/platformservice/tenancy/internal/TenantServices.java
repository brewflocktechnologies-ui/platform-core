package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.tenancy.IdempotencyKeys;
import com.brewflock.platformservice.tenancy.TenantAudit;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** The module's audit and idempotency services, on its own tables. */
@Component
class TenantServices implements TenantAudit, IdempotencyKeys {

    private final TenantStore store;
    private final TenantTransaction transaction;

    TenantServices(TenantStore store, TenantTransaction transaction) {
        this.store = store;
        this.transaction = transaction;
    }

    @Override
    public void record(UUID tenantId, UUID actorUserId, String action, String resourceType, UUID resourceId, String role) {
        store.record(tenantId, actorUserId, action, resourceType, resourceId, role);
    }

    @Override
    public void recordValue(UUID tenantId, UUID actorUserId, String action, String resourceType, UUID resourceId,
                            String value) {
        store.record(tenantId, actorUserId, action, resourceType, resourceId, "value", value);
    }

    @Override
    public Optional<UUID> claim(UUID userId, String key, String request, UUID resourceId) {
        // The keys are the user's own, under their row-level security setting
        transaction.useUser(userId);
        String hash = hash(request);
        if (store.claim(userId, key, hash, resourceId)) {
            return Optional.empty();
        }
        TenantStore.Request earlier = store.request(userId, key);
        if (!earlier.hash().equals(hash)) {
            throw new DomainException(DomainException.Kind.UNPROCESSABLE,
                    "This Idempotency-Key was used for a different request");
        }
        return Optional.of(earlier.resourceId());
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

}
