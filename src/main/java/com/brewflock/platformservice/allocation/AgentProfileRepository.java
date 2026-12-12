package com.brewflock.platformservice.allocation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AgentProfileRepository extends Repository<AgentProfile, UUID> {

    Optional<AgentProfile> findByIdAndTenantId(UUID id, UUID tenantId);

    boolean existsByIdAndTenantId(UUID id, UUID tenantId);

    /** Agents of the inbox that can be given work automatically: online and below capacity, least loaded first. */
    @Query("""
            select a from AgentProfile a
            where a.tenantId = :tenantId
              and a.availability = com.brewflock.platformservice.allocation.Availability.ONLINE
              and a.activeCount < a.maxActive
              and exists (select 1 from InboxAgent ia
                          where ia.tenantId = :tenantId and ia.inboxId = :inboxId and ia.agentId = a.id)
            order by a.activeCount asc, a.id asc
            """)
    List<AgentProfile> findAutoAssignable(@Param("tenantId") UUID tenantId, @Param("inboxId") UUID inboxId);

    /**
     * Same agents as {@link #findAutoAssignable}, with their rows locked until the transaction ends.
     * Ordered by id so that every bulk run takes these locks in the same order: two runs that share
     * agents then wait for each other instead of deadlocking.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from AgentProfile a
            where a.tenantId = :tenantId
              and a.availability = com.brewflock.platformservice.allocation.Availability.ONLINE
              and a.activeCount < a.maxActive
              and exists (select 1 from InboxAgent ia
                          where ia.tenantId = :tenantId and ia.inboxId = :inboxId and ia.agentId = a.id)
            order by a.id asc
            """)
    List<AgentProfile> lockAutoAssignable(@Param("tenantId") UUID tenantId, @Param("inboxId") UUID inboxId);

    // The three @Modifying updates below deliberately do not use clearAutomatically. Clearing the
    // persistence context would detach the conversation that the caller is about to change in the same
    // transaction (tryAssign) and drop a bulk run's pending changes. Nothing reads an AgentProfile
    // entity again after one of these updates, so a stale copy is never used.

    /**
     * Takes one unit of the agent's capacity, atomically. The WHERE clause is the concurrency guard:
     * two transactions cannot both push an agent past max_active.
     *
     * @return 1 if capacity was taken, 0 if the agent has none left or its availability is not allowed
     */
    @Modifying
    @Query("""
            update AgentProfile a
            set a.activeCount = a.activeCount + 1, a.version = a.version + 1, a.updatedBy = :updatedBy
            where a.id = :agentId and a.tenantId = :tenantId
              and a.availability in :allowed
              and a.activeCount < a.maxActive
            """)
    int claimCapacity(@Param("tenantId") UUID tenantId, @Param("agentId") UUID agentId,
                      @Param("allowed") Collection<Availability> allowed, @Param("updatedBy") String updatedBy);

    /** Gives back one unit of capacity. Never goes below zero. */
    @Modifying
    @Query("""
            update AgentProfile a
            set a.activeCount = a.activeCount - 1, a.version = a.version + 1, a.updatedBy = :updatedBy
            where a.id = :agentId and a.tenantId = :tenantId and a.activeCount > 0
            """)
    int releaseCapacity(@Param("tenantId") UUID tenantId, @Param("agentId") UUID agentId,
                        @Param("updatedBy") String updatedBy);

    /** @return 1 if the agent exists in the tenant, 0 otherwise */
    @Modifying
    @Query("""
            update AgentProfile a
            set a.availability = :availability, a.version = a.version + 1, a.updatedBy = :updatedBy
            where a.id = :agentId and a.tenantId = :tenantId
            """)
    int updateAvailability(@Param("tenantId") UUID tenantId, @Param("agentId") UUID agentId,
                           @Param("availability") Availability availability, @Param("updatedBy") String updatedBy);
}
