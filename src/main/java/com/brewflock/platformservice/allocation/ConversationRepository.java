package com.brewflock.platformservice.allocation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface ConversationRepository extends JpaRepository<Conversation, Long> {
    Optional<Conversation> findByConversationId(String conversationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Conversation c WHERE c.id = :id")
    Optional<Conversation> findByIdWithLock(@Param("id") Long id);

    List<Conversation> findByInboxIdAndStatus(Long inboxId, ConversationStatus status);

    @Query("SELECT c FROM Conversation c WHERE c.inboxId = :inboxId AND c.status = :status ORDER BY c.createdAt ASC LIMIT :limit")
    List<Conversation> findUnassignedByInbox(@Param("inboxId") Long inboxId,
                                             @Param("status") ConversationStatus status,
                                             @Param("limit") int limit);
}
