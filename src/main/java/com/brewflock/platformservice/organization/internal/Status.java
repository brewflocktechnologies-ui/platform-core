package com.brewflock.platformservice.organization.internal;

/** Lifecycle of an organization and of a workspace. Archiving is final. */
enum Status {
    ACTIVE, SUSPENDED, ARCHIVED;

    boolean canBecome(Status next) {
        return switch (this) {
            case ACTIVE -> next == SUSPENDED || next == ARCHIVED;
            case SUSPENDED -> next == ACTIVE || next == ARCHIVED;
            case ARCHIVED -> false;
        };
    }
}
