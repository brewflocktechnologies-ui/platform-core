package com.brewflock.platformservice.tenancy.internal.domain;

public enum TenantStatus {
    PROVISIONING, ACTIVE, SUSPENDED, ARCHIVED, DELETED;

    /** Archiving and deletion have no transition yet: nothing asks for them. */
    public boolean canBecome(TenantStatus next) {
        return switch (this) {
            case PROVISIONING, SUSPENDED -> next == ACTIVE;
            case ACTIVE -> next == SUSPENDED;
            case ARCHIVED, DELETED -> false;
        };
    }
}
