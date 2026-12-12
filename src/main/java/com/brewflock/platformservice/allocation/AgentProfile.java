package com.brewflock.platformservice.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.util.UUID;

/**
 * platform.chat_agent_profile, read-only as an entity. availability and
 * active_count are only changed through the conditional updates in {@link AgentProfileRepository}.
 */
@Entity
@Table(name = "chat_agent_profile")
public class AgentProfile {
    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false)
    private int maxActive;

    @Column(nullable = false, updatable = false)
    private int activeCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Availability availability;

    @Version
    private long version;

    @Column(nullable = false)
    private String updatedBy;

    protected AgentProfile() {
        // Required by JPA
    }

    public AgentProfile(UUID id, UUID tenantId, UUID userId, int maxActive, int activeCount, Availability availability) {
        this.id = id;
        this.tenantId = tenantId;
        this.userId = userId;
        this.maxActive = maxActive;
        this.activeCount = activeCount;
        this.availability = availability;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getUserId() { return userId; }
    public int getMaxActive() { return maxActive; }
    public int getActiveCount() { return activeCount; }
    public Availability getAvailability() { return availability; }
    public long getVersion() { return version; }
    public String getUpdatedBy() { return updatedBy; }

}
