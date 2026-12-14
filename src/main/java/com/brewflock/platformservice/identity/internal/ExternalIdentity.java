package com.brewflock.platformservice.identity.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

/** platform.external_identity: unique on (issuer, subject). Written once, never changed. */
@Entity
@Immutable
@Table(name = "external_identity")
class ExternalIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID userId;
    private String issuer;
    private String subject;
    private Instant createdAt;
    private String createdBy;

    protected ExternalIdentity() {
    }

    ExternalIdentity(UUID userId, String issuer, String subject, String createdBy) {
        this.userId = userId;
        this.issuer = issuer;
        this.subject = subject;
        this.createdAt = Instant.now();
        this.createdBy = createdBy;
    }

    UUID getUserId() {
        return userId;
    }
}
