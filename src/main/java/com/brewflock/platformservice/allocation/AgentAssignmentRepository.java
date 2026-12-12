package com.brewflock.platformservice.allocation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AgentAssignmentRepository extends JpaRepository<AgentAssignment, Long> {
    Optional<AgentAssignment> findByConversationIdAndUnassignedAtIsNull(Long conversationId);
    
    @Query("SELECT COUNT(aa) FROM AgentAssignment aa WHERE aa.agentId = :agentId " +
           "AND aa.createdAt >= :startTime AND aa.unassignedAt IS NULL")
    long countActiveAssignmentsSince(@Param("agentId") Long agentId, @Param("startTime") LocalDateTime startTime);
    
    @Query("SELECT COUNT(aa) FROM AgentAssignment aa WHERE aa.agentId = :agentId " +
           "AND aa.createdAt >= :startTime AND aa.createdAt <= :endTime")
    long countAssignmentsInTimeWindow(@Param("agentId") Long agentId, 
                                      @Param("startTime") LocalDateTime startTime,
                                      @Param("endTime") LocalDateTime endTime);
    
    List<AgentAssignment> findByAgentIdAndCreatedAtGreaterThanOrderByCreatedAtDesc(Long agentId, LocalDateTime createdAt);
}
