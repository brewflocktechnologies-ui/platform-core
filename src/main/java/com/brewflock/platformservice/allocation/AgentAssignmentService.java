package com.brewflock.platformservice.allocation;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Handles atomic single assignment with database locking to prevent race conditions.
 */
@Service
public class AgentAssignmentService {
    private final ConversationRepository conversationRepository;
    private final AgentRepository agentRepository;
    private final AgentAssignmentRepository assignmentRepository;
    private final RateLimiter rateLimiter;
    private final ApplicationEventPublisher eventPublisher;

    public AgentAssignmentService(ConversationRepository conversationRepository,
                                  AgentRepository agentRepository,
                                  AgentAssignmentRepository assignmentRepository,
                                  RateLimiter rateLimiter,
                                  ApplicationEventPublisher eventPublisher) {
        this.conversationRepository = conversationRepository;
        this.agentRepository = agentRepository;
        this.assignmentRepository = assignmentRepository;
        this.rateLimiter = rateLimiter;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Assign a single conversation to an agent atomically.
     * Uses pessimistic locking to prevent race conditions.
     * 
     * @throws AllocationException if assignment fails
     */
    @Transactional
    public AssignmentResult assignConversation(Long conversationId, Long agentId, Long inboxId) {
        // Lock conversation for update to prevent concurrent assignments
        Optional<Conversation> conversationOpt = conversationRepository.findByIdWithLock(conversationId);
        
        if (conversationOpt.isEmpty()) {
            throw new AllocationException("Conversation not found: " + conversationId);
        }

        Conversation conversation = conversationOpt.get();

        // Verify conversation is unassigned
        if (conversation.getStatus() != ConversationStatus.UNASSIGNED) {
            throw new AllocationException("Conversation already assigned or not in unassigned state");
        }

        // Verify agent exists and is available
        Optional<Agent> agentOpt = agentRepository.findById(agentId);
        if (agentOpt.isEmpty()) {
            throw new AllocationException("Agent not found: " + agentId);
        }

        Agent agent = agentOpt.get();
        if (agent.getStatus() == AgentStatus.OFFLINE) {
            throw new AllocationException("Agent is offline: " + agentId);
        }

        // Check rate limit
        if (rateLimiter.isRateLimited(agentId)) {
            throw new AllocationException("Agent rate limit exceeded: " + agentId);
        }

        // Perform assignment
        conversation.setAgentId(agentId);
        conversation.setStatus(ConversationStatus.ASSIGNED);
        conversation.setAssignedAt(LocalDateTime.now());
        conversationRepository.save(conversation);

        // Record assignment
        AgentAssignment assignment = new AgentAssignment();
        assignment.setAgentId(agentId);
        assignment.setConversationId(conversationId);
        assignment.setInboxId(inboxId);
        assignmentRepository.save(assignment);

        // Update agent status if needed
        if (agent.getStatus() == AgentStatus.ONLINE) {
            agent.setStatus(AgentStatus.BUSY);
            agent.setLastActivityAt(LocalDateTime.now());
            agentRepository.save(agent);
        }

        // Record rate limit
        rateLimiter.recordAssignment(agentId);

        // Publish assignment event
        eventPublisher.publishEvent(new ConversationAssignedEvent(conversationId, agentId, inboxId));

        return new AssignmentResult(conversationId, agentId, true, "Successfully assigned");
    }

    /**
     * Unassign a conversation from an agent
     */
    @Transactional
    public void unassignConversation(Long conversationId) {
        Optional<Conversation> conversationOpt = conversationRepository.findById(conversationId);
        
        if (conversationOpt.isEmpty()) {
            throw new AllocationException("Conversation not found: " + conversationId);
        }

        Conversation conversation = conversationOpt.get();
        if (conversation.getAgentId() == null) {
            throw new AllocationException("Conversation is not assigned");
        }

        // Update assignment record
        Optional<AgentAssignment> assignmentOpt = 
            assignmentRepository.findByConversationIdAndUnassignedAtIsNull(conversationId);
        
        if (assignmentOpt.isPresent()) {
            AgentAssignment assignment = assignmentOpt.get();
            assignment.setUnassignedAt(LocalDateTime.now());
            assignmentRepository.save(assignment);
        }

        // Update conversation
        conversation.setAgentId(null);
        conversation.setStatus(ConversationStatus.UNASSIGNED);
        conversationRepository.save(conversation);

        // Publish unassignment event
        eventPublisher.publishEvent(new ConversationUnassignedEvent(conversationId));
    }
}
