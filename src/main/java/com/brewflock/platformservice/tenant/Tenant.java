package com.brewflock.platformservice.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.util.UUID;

/** Read-only view of platform.tenant. Rows are created by the platform-db repository. */
@Entity
@Table(name = "tenant")
@Immutable
public class Tenant {
    public static final String ACTIVE = "ACTIVE";

    @Id
    private UUID id;
    @Column(length = 100)
    private String tenantKey;
    @Column(length = 30)
    private String status;

    protected Tenant() {
        // Required by JPA
    }

    public Tenant(UUID id, String tenantKey, String status) {
        this.id = id;
        this.tenantKey = tenantKey;
        this.status = status;
    }

    public UUID getId() { return id; }
    public String getTenantKey() { return tenantKey; }
    public String getStatus() { return status; }
    public boolean isActive() { return ACTIVE.equals(status); }
}
