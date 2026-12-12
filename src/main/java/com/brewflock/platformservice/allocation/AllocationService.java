package com.brewflock.platformservice.allocation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Bulk assignment service with filtering and selection strategies.
 */
@Service
public class AllocationService {
    private final ConversationRepository conversationRepository;
    private final AgentRepository agentRepository;
    private final AgentAssignmentService agentAssignmentService;
    private final RoundRobinSelector roundRobinSelector;
    private final OnlineStatusTracker onlineStatusTracker;

    public AllocationService(ConversationRepository conversationRepository,
                            AgentRepository agentRepository,
                            AgentAssignmentService agentAssignmentService,
                            RoundRobinSelector roundRobinSelector,
                            OnlineStatusTracker onlineStatusTracker) {
        this.conversationRepository = conversationRepository;
        this.agentRepository = agentRepository;
        this.agentAssignmentService = agentAssignmentService;
        this.roundRobinSelector = roundRobinSelector;
        this.onlineStatusTracker = onlineStatusTracker;
    }

    /**
     * Bulk assign unassigned conversations to available agents using round-robin
     */
    @Transactional
    public BulkAssignmentResult bulkAssignConversations(Long inboxId, int maxAssignments) {
        // Get unassigned conversations
        List<Conversation> unassignedConversations = 
            conversationRepository.findUnassignedByInbox(inboxId, ConversationStatus.UNASSIGNED, maxAssignments);

        // Get available agents
        List<Agent> availableAgents = getAvailableAgents(inboxId);

        if (availableAgents.isEmpty()) {
            return new BulkAssignmentResult(0, 0, "No available agents");
        }

        List<AssignmentResult> results = new ArrayList<>();
        
        for (Conversation conversation : unassignedConversations) {
            try {
                Optional<Agent> selectedAgent = roundRobinSelector.selectNextAgent(inboxId, availableAgents);
                
                if (selectedAgent.isPresent()) {
                    AssignmentResult result = agentAssignmentService.assignConversation(
                        conversation.getId(),
                        selectedAgent.get().getId(),
                        inboxId
                    );
                    results.add(result);
                } else {
                    results.add(new AssignmentResult(conversation.getId(), null, false, "No available agents (rate limited)"));
                }
            } catch (AllocationException e) {
                results.add(new AssignmentResult(conversation.getId(), null, false, e.getMessage()));
            }
        }

        long successCount = results.stream().filter(r -> r.isSuccess()).count();
        return new BulkAssignmentResult((int) successCount, unassignedConversations.size(), 
                                       "Assigned " + successCount + " of " + unassignedConversations.size());
    }

    /**
     * Get available agents for an inbox (filtered by online status and not offline)
     */
    public List<Agent> getAvailableAgents(Long inboxId) {
        List<Agent> agents = agentRepository.findAvailableAgentsByInbox(inboxId);
        
        // Filter by online status from Redis
        List<Agent> onlineAgents = new ArrayList<>();
        for (Agent agent : agents) {
            if (onlineStatusTracker.isAgentOnline(agent.getId(), inboxId)) {
                onlineAgents.add(agent);
            }
        }
        
        return onlineAgents;
    }

    /**
     * Get round-robin queue status for an inbox
     */
    public AllocationQueueStatus getQueueStatus(Long inboxId) {
        List<Agent> availableAgents = getAvailableAgents(inboxId);
        List<Conversation> unassignedConversations = 
            conversationRepository.findUnassignedByInbox(inboxId, ConversationStatus.UNASSIGNED, Integer.MAX_VALUE);

        List<Agent> agentsWithStatus = new ArrayList<>();
        for (Agent agent : availableAgents) {
            agentsWithStatus.add(agent);
        }

        AllocationQueueStatus status = new AllocationQueueStatus();
        status.setInboxId(inboxId);
        status.setAvailableAgents(agentsWithStatus);
        status.setUnassignedConversations(unassignedConversations);
        status.setQueueLength(unassignedConversations.size());
        return status;
    }
}
