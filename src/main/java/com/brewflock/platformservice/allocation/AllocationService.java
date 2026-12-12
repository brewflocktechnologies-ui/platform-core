package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.TenantSession;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.UUID;

/** Bulk distribution and the read views of an inbox. Holds no state between requests. */
@Service
public class AllocationService {
    /**
     * Upper bound for one bulk run. The run is one transaction that holds row locks on its
     * conversations and on the inbox's available agents until it commits, so other assignments and
     * status changes for those agents wait for it. Keep this small enough that the wait is short.
     */
    static final int MAX_BULK = 100;
    /** How many waiting conversations the queue view lists; the total is reported separately. */
    static final int QUEUE_PREVIEW = 100;

    private final ChatConversationRepository conversations;
    private final AgentProfileRepository agents;
    private final AgentAssignmentService agentAssignmentService;
    private final TenantSession tenantSession;

    public AllocationService(ChatConversationRepository conversations,
                             AgentProfileRepository agents,
                             AgentAssignmentService agentAssignmentService,
                             TenantSession tenantSession) {
        this.conversations = conversations;
        this.agents = agents;
        this.agentAssignmentService = agentAssignmentService;
        this.tenantSession = tenantSession;
    }

    /**
     * Distribute waiting conversations of an inbox, highest priority and oldest first, each to the
     * agent with the fewest active conversations.
     */
    @Transactional
    public BulkAssignmentResult bulkAssignConversations(UUID tenantId, UUID inboxId, int maxAssignments) {
        if (maxAssignments < 1 || maxAssignments > MAX_BULK) {
            throw new AllocationException("maxAssignments must be between 1 and " + MAX_BULK);
        }
        tenantSession.apply(tenantId);

        List<ChatConversation> waiting = conversations.lockAssignable(tenantId, inboxId, Limit.of(maxAssignments));
        if (waiting.isEmpty()) {
            return new BulkAssignmentResult(0, 0, "Assigned 0 of 0");
        }
        PriorityQueue<Candidate> candidates = new PriorityQueue<>(
                Comparator.comparingInt(Candidate::load).thenComparing(Candidate::agentId));
        // Locked up front, in id order: see lockAutoAssignable for why
        for (AgentProfile agent : agents.lockAutoAssignable(tenantId, inboxId)) {
            candidates.add(new Candidate(agent.getId(), agent.getActiveCount(), agent.getMaxActive()));
        }
        if (candidates.isEmpty()) {
            return new BulkAssignmentResult(0, waiting.size(), "No available agents");
        }

        int assigned = 0;
        for (ChatConversation conversation : waiting) {
            if (!assignToLeastLoaded(conversation, candidates)) {
                break; // no agent has capacity left
            }
            assigned++;
        }
        return new BulkAssignmentResult(assigned, waiting.size(), "Assigned " + assigned + " of " + waiting.size());
    }

    /**
     * Tries candidates from least loaded upward. The database still decides (see claimCapacity); a
     * candidate it refuses is dropped for the rest of the run.
     */
    private boolean assignToLeastLoaded(ChatConversation conversation, PriorityQueue<Candidate> candidates) {
        while (!candidates.isEmpty()) {
            Candidate candidate = candidates.poll();
            if (agentAssignmentService.tryAssign(conversation, candidate.agentId(), AgentAssignmentService.AUTOMATIC)) {
                if (candidate.load() + 1 < candidate.max()) {
                    candidates.add(new Candidate(candidate.agentId(), candidate.load() + 1, candidate.max()));
                }
                return true;
            }
        }
        return false;
    }

    /** Agents of the inbox that are online and below capacity. */
    @Transactional(readOnly = true)
    public List<AgentView> getAvailableAgents(UUID tenantId, UUID inboxId) {
        tenantSession.apply(tenantId);
        return agents.findAutoAssignable(tenantId, inboxId).stream().map(AgentView::of).toList();
    }

    @Transactional(readOnly = true)
    public AllocationQueueStatus getQueueStatus(UUID tenantId, UUID inboxId) {
        tenantSession.apply(tenantId);
        List<AgentView> available = agents.findAutoAssignable(tenantId, inboxId).stream().map(AgentView::of).toList();
        List<ConversationView> waiting = conversations.findAssignable(tenantId, inboxId, Limit.of(QUEUE_PREVIEW))
                .stream().map(ConversationView::of).toList();
        return new AllocationQueueStatus(inboxId, available, waiting, conversations.countAssignable(tenantId, inboxId));
    }

    /** @throws ResourceNotFoundException if the agent does not exist in the tenant */
    @Transactional
    public void updateAvailability(UUID tenantId, UUID agentId, Availability availability) {
        tenantSession.apply(tenantId);
        if (agents.updateAvailability(tenantId, agentId, availability, AgentAssignmentService.ACTOR) == 0) {
            throw new ResourceNotFoundException("Agent not found");
        }
    }

    private record Candidate(UUID agentId, int load, int max) {
    }
}
