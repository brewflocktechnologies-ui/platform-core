package com.brewflock.platformservice.identity.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** platform.platform_user. Global: not owned by a tenant. */
@Entity
@Table(name = "platform_user")
class PlatformUser {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String displayName;
    private String email;
    @Enumerated(EnumType.STRING)
    private UserStatus status;
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;

    protected PlatformUser() {
    }

    PlatformUser(String displayName, String email, String createdBy) {
        this.displayName = displayName;
        this.email = email;
        this.status = UserStatus.ACTIVE;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
        this.createdBy = createdBy;
        this.updatedBy = createdBy;
    }

    UUID getId() {
        return id;
    }

    String getDisplayName() {
        return displayName;
    }

    String getEmail() {
        return email;
    }

    UserStatus getStatus() {
        return status;
    }
}
