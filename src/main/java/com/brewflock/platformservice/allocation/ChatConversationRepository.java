package com.brewflock.platformservice.allocation;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChatConversationRepository extends Repository<ChatConversation, UUID> {
    String ASSIGNABLE = """
            from ChatConversation c
            where c.tenantId = :tenantId and c.inboxId = :inboxId
              and c.assignmentStatus = com.brewflock.platformservice.allocation.AssignmentStatus.UNASSIGNED
              and c.status in (com.brewflock.platformservice.allocation.ConversationStatus.OPEN, com.brewflock.platformservice.allocation.ConversationStatus.PENDING)
            """;

    /** Locks the row until the transaction ends, so two assignments of one conversation run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ChatConversation c where c.id = :id and c.tenantId = :tenantId")
    Optional<ChatConversation> findForUpdate(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    /** Conversations waiting for an agent: highest priority first, then oldest. */
    @Query("select c " + ASSIGNABLE + " order by c.priority desc, c.createdAt asc")
    List<ChatConversation> findAssignable(@Param("tenantId") UUID tenantId, @Param("inboxId") UUID inboxId, Limit limit);

    @Query("select count(c) " + ASSIGNABLE)
    long countAssignable(@Param("tenantId") UUID tenantId, @Param("inboxId") UUID inboxId);

    /**
     * Same as {@link #findAssignable} but locks the rows and skips any that another transaction has
     * already locked (lock timeout -2 = SKIP LOCKED), so concurrent bulk runs never wait on or
     * double-handle the same conversation.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select c " + ASSIGNABLE + " order by c.priority desc, c.createdAt asc")
    List<ChatConversation> lockAssignable(@Param("tenantId") UUID tenantId, @Param("inboxId") UUID inboxId, Limit limit);
}
