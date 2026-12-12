package com.brewflock.platformservice.allocation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AgentRepository extends JpaRepository<Agent, Long> {
    Optional<Agent> findByAgentId(String agentId);
    
    List<Agent> findByInboxIdAndStatus(Long inboxId, AgentStatus status);
    
    @Query("SELECT a FROM Agent a WHERE a.inboxId = :inboxId AND a.status IN ('ONLINE', 'BUSY')")
    List<Agent> findAvailableAgentsByInbox(@Param("inboxId") Long inboxId);
    
    @Query(value = "SELECT * FROM agents WHERE inbox_id = :inboxId AND status = :status ORDER BY last_activity_at DESC LIMIT 1", 
           nativeQuery = true)
    Optional<Agent> findMostRecentActiveAgent(@Param("inboxId") Long inboxId, @Param("status") String status);
}
