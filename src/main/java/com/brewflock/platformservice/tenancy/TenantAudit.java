package com.brewflock.platformservice.tenancy;

import java.util.UUID;

/** Writes the audit entry and outbox event of a change, inside the transaction that makes it. */
public interface TenantAudit {

    /** {@code role} is the role name involved, or null. Ids and names only: never free text. */
    void record(UUID tenantId, UUID actorUserId, String action, String resourceType, UUID resourceId, String role);

    /** As {@link #record} for a changed setting: {@code value} is a code from a fixed set, never free text. */
    void recordValue(UUID tenantId, UUID actorUserId, String action, String resourceType, UUID resourceId,
                     String value);
}
