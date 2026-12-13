package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.TenantSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The single write path for assignments. Three guards keep it correct under concurrency:
 * a row lock on the conversation, a conditional update that takes agent capacity, and the
 * unique index that allows one active assignment per conversation.
 */
@Service
public class AgentAssignmentService {
    /** Written to created_by / updated_by until requests carry a user identity. */
    static final String ACTOR = "platform-core";
    private static final Logger log = LoggerFactory.getLogger(AgentAssignmentService.class);

    /** A person may hand a conversation to an agent who is away or busy, but never to one who is offline. */
    static final Set<Availability> MANUAL = EnumSet.of(Availability.ONLINE, Availability.AWAY, Availability.BUSY);
    /** Automatic distribution only considers agents who are online. */
    static final Set<Availability> AUTOMATIC = EnumSet.of(Availability.ONLINE);

    private final ChatConversationRepository conversations;
    private final AgentProfileRepository agents;
    private final InboxAgentRepository inboxAgents;
    private final ConversationAssignmentRepository assignments;
    private final TenantSession tenantSession;
    private final ApplicationEventPublisher eventPublisher;

    public AgentAssignmentService(ChatConversationRepository conversations,
                                  AgentProfileRepository agents,
                                  InboxAgentRepository inboxAgents,
                                  ConversationAssignmentRepository assignments,
                                  TenantSession tenantSession,
                                  ApplicationEventPublisher eventPublisher) {
        this.conversations = conversations;
        this.agents = agents;
        this.inboxAgents = inboxAgents;
        this.assignments = assignments;
        this.tenantSession = tenantSession;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Assign one conversation to a named agent.
     *
     * @throws ResourceNotFoundException if the conversation or agent does not exist in the tenant
     * @throws AllocationException       if the assignment is not allowed
     */
    @Transactional
    public AssignmentResult assignConversation(UUID tenantId, UUID conversationId, UUID agentId) {
        tenantSession.apply(tenantId);

        ChatConversation conversation = conversations.findForUpdate(tenantId, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
        if (!conversation.isAssignable()) {
            throw new AllocationException("Conversation already assigned or not in unassigned state");
        }
        if (!agents.existsByIdAndTenantId(agentId, tenantId)) {
            throw new ResourceNotFoundException("Agent not found");
        }
        if (!inboxAgents.existsByTenantIdAndInboxIdAndAgentId(tenantId, conversation.getInboxId(), agentId)) {
            throw new AllocationException("Agent is not a member of the conversation's inbox");
        }
        if (!tryAssign(conversation, agentId, MANUAL)) {
            throw new AllocationException("Agent is offline or has no free capacity");
        }
        return new AssignmentResult(conversationId, agentId, true, "Successfully assigned");
    }

    /**
     * Gives a conversation to an agent if the agent has capacity. The caller must hold the row lock on
     * the conversation, have checked that it is assignable, and have applied the tenant session.
     * Deliberately not transactional and non-throwing, so a bulk run can try the next agent without
     * marking its transaction for rollback.
     *
     * @return false if the agent's availability is not in {@code allowed} or it is at capacity
     */
    public boolean tryAssign(ChatConversation conversation, UUID agentId, Collection<Availability> allowed) {
        UUID tenantId = conversation.getTenantId();
        if (agents.claimCapacity(tenantId, agentId, allowed, ACTOR) == 0) {
            return false;
        }
        conversation.assignTo(agentId, ACTOR);
        assignments.save(new ConversationAssignment(tenantId, conversation.getId(), agentId, Instant.now(), ACTOR));
        eventPublisher.publishEvent(
                new ConversationAssignedEvent(tenantId, conversation.getId(), agentId, conversation.getInboxId()));
        return true;
    }

    /**
     * Take a conversation away from its agent and free the agent's capacity. Anything that later ends
     * a conversation (resolve, close) must release capacity the same way.
     */
    @Transactional
    public void unassignConversation(UUID tenantId, UUID conversationId, String reason) {
        tenantSession.apply(tenantId);

        ChatConversation conversation = conversations.findForUpdate(tenantId, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
        UUID agentId = conversation.getAssignedAgentId();
        if (agentId == null) {
            throw new AllocationException("Conversation is not assigned");
        }

        assignments.findByTenantIdAndConversationIdAndEndedAtIsNull(tenantId, conversationId)
                .ifPresentOrElse(assignment -> assignment.end(Instant.now(), reason, ACTOR),
                        () -> log.warn("Conversation {} of tenant {} was assigned to agent {} without an active assignment row",
                                conversationId, tenantId, agentId));
        conversation.unassign(ACTOR);
        agents.releaseCapacity(tenantId, agentId, ACTOR);

        eventPublisher.publishEvent(new ConversationUnassignedEvent(tenantId, conversationId, agentId));
    }

    /**
     * Records that a conversation without an agent is waiting in a queue. Goes through the entity, so
     * that a change still pending in the same transaction does not overwrite it.
     */
    @Transactional
    public void markQueued(UUID tenantId, UUID conversationId) {
        tenantSession.apply(tenantId);
        conversations.findForUpdate(tenantId, conversationId)
                .filter(ChatConversation::isAssignable)
                .ifPresent(conversation -> conversation.queue(ACTOR));
    }

    /**
     * Gives a waiting conversation to the best free agent of its inbox: the lowest load, then the one
     * assigned longest ago.
     *
     * @return the chosen agent, or empty if the conversation is no longer assignable or nobody is free
     */
    @Transactional
    public Optional<UUID> autoAssign(UUID tenantId, UUID conversationId) {
        tenantSession.apply(tenantId);

        ChatConversation conversation = conversations.findForUpdate(tenantId, conversationId)
                .filter(ChatConversation::isAssignable)
                .orElse(null);
        if (conversation == null) {
            return Optional.empty();
        }
        List<AgentProfile> eligible = agents.lockAutoAssignable(tenantId, conversation.getInboxId());
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, Instant> lastAssigned = assignments
                .lastAssignments(tenantId, eligible.stream().map(AgentProfile::getId).toList()).stream()
                .collect(Collectors.toMap(LastAssignment::agentId, LastAssignment::assignedAt));
        Comparator<AgentProfile> order = Comparator.comparingInt(AgentProfile::getActiveCount)
                .thenComparing(agent -> lastAssigned.getOrDefault(agent.getId(), Instant.EPOCH));
        return eligible.stream()
                .sorted(order)
                .map(AgentProfile::getId)
                .filter(agentId -> tryAssign(conversation, agentId, AUTOMATIC))
                .findFirst();
    }
}
