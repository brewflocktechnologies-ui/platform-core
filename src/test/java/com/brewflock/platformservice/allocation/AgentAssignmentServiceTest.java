package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.TenantSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentAssignmentServiceTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID INBOX = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();

    @Mock
    private ChatConversationRepository conversations;
    @Mock
    private AgentProfileRepository agents;
    @Mock
    private InboxAgentRepository inboxAgents;
    @Mock
    private ConversationAssignmentRepository assignments;
    @Mock
    private TenantSession tenantSession;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @InjectMocks
    private AgentAssignmentService service;

    private static ChatConversation conversation(AssignmentStatus assignmentStatus, UUID assignedAgent) {
        return new ChatConversation(CONVERSATION, TENANT, INBOX, ConversationStatus.OPEN, assignmentStatus,
                assignedAgent, 0, Instant.now());
    }

    private void givenAssignableConversationAndMemberAgent(ChatConversation conversation) {
        when(conversations.findForUpdate(TENANT, CONVERSATION)).thenReturn(Optional.of(conversation));
        when(agents.existsByIdAndTenantId(AGENT, TENANT)).thenReturn(true);
        when(inboxAgents.existsByTenantIdAndInboxIdAndAgentId(TENANT, INBOX, AGENT)).thenReturn(true);
    }

    private void givenCapacity(int rowsUpdated) {
        when(agents.claimCapacity(TENANT, AGENT, AgentAssignmentService.MANUAL, AgentAssignmentService.ACTOR))
                .thenReturn(rowsUpdated);
    }

    @Test
    void assign_appliesTenantBeforeTouchingData() {
        givenAssignableConversationAndMemberAgent(conversation(AssignmentStatus.UNASSIGNED, null));
        givenCapacity(1);

        service.assignConversation(TENANT, CONVERSATION, AGENT);

        InOrder order = inOrder(tenantSession, conversations);
        order.verify(tenantSession).apply(TENANT);
        order.verify(conversations).findForUpdate(TENANT, CONVERSATION);
    }

    @Test
    void assign_success_updatesConversationRecordsHistoryAndPublishesEvent() {
        ChatConversation conversation = conversation(AssignmentStatus.UNASSIGNED, null);
        givenAssignableConversationAndMemberAgent(conversation);
        givenCapacity(1);

        AssignmentResult result = service.assignConversation(TENANT, CONVERSATION, AGENT);

        assertThat(result.success()).isTrue();
        assertThat(result.agentId()).isEqualTo(AGENT);
        assertThat(conversation.getAssignedAgentId()).isEqualTo(AGENT);
        assertThat(conversation.getAssignmentStatus()).isEqualTo(AssignmentStatus.ASSIGNED);

        ArgumentCaptor<ConversationAssignment> saved = ArgumentCaptor.forClass(ConversationAssignment.class);
        verify(assignments).save(saved.capture());
        assertThat(saved.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getValue().getConversationId()).isEqualTo(CONVERSATION);
        assertThat(saved.getValue().getAgentId()).isEqualTo(AGENT);
        assertThat(saved.getValue().getEndedAt()).isNull();
        assertThat(saved.getValue().getCreatedBy()).isEqualTo(AgentAssignmentService.ACTOR);

        verify(eventPublisher).publishEvent(new ConversationAssignedEvent(TENANT, CONVERSATION, AGENT, INBOX));
    }

    @Test
    void assign_unknownConversation_isNotFound() {
        when(conversations.findForUpdate(TENANT, CONVERSATION)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assignConversation(TENANT, CONVERSATION, AGENT))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Conversation not found");
    }

    @Test
    void assign_alreadyAssignedConversation_isRejectedWithoutTakingCapacity() {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.ASSIGNED, UUID.randomUUID())));

        assertThatThrownBy(() -> service.assignConversation(TENANT, CONVERSATION, AGENT))
                .isInstanceOf(AllocationException.class);
        verify(agents, never()).claimCapacity(any(), any(), any(), any());
    }

    @Test
    void assign_unknownAgent_isNotFound() {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.UNASSIGNED, null)));
        when(agents.existsByIdAndTenantId(AGENT, TENANT)).thenReturn(false);

        assertThatThrownBy(() -> service.assignConversation(TENANT, CONVERSATION, AGENT))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Agent not found");
    }

    @Test
    void assign_agentNotInInbox_isRejected() {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.UNASSIGNED, null)));
        when(agents.existsByIdAndTenantId(AGENT, TENANT)).thenReturn(true);
        when(inboxAgents.existsByTenantIdAndInboxIdAndAgentId(TENANT, INBOX, AGENT)).thenReturn(false);

        assertThatThrownBy(() -> service.assignConversation(TENANT, CONVERSATION, AGENT))
                .isInstanceOf(AllocationException.class).hasMessageContaining("not a member");
        verify(agents, never()).claimCapacity(any(), any(), any(), any());
    }

    @Test
    void assign_agentWithoutCapacity_isRejectedAndNothingIsWritten() {
        ChatConversation conversation = conversation(AssignmentStatus.UNASSIGNED, null);
        givenAssignableConversationAndMemberAgent(conversation);
        givenCapacity(0);

        assertThatThrownBy(() -> service.assignConversation(TENANT, CONVERSATION, AGENT))
                .isInstanceOf(AllocationException.class).hasMessageContaining("capacity");
        assertThat(conversation.getAssignmentStatus()).isEqualTo(AssignmentStatus.UNASSIGNED);
        verify(assignments, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void unassign_endsHistoryRowFreesCapacityAndPublishesEvent() {
        ChatConversation conversation = conversation(AssignmentStatus.ASSIGNED, AGENT);
        ConversationAssignment active = new ConversationAssignment(TENANT, CONVERSATION, AGENT, Instant.now(), "x");
        when(conversations.findForUpdate(TENANT, CONVERSATION)).thenReturn(Optional.of(conversation));
        when(assignments.findByTenantIdAndConversationIdAndEndedAtIsNull(TENANT, CONVERSATION))
                .thenReturn(Optional.of(active));

        service.unassignConversation(TENANT, CONVERSATION, "agent left");

        verify(tenantSession).apply(TENANT);
        assertThat(active.getEndedAt()).isNotNull();
        assertThat(active.getReason()).isEqualTo("agent left");
        assertThat(conversation.getAssignedAgentId()).isNull();
        assertThat(conversation.getAssignmentStatus()).isEqualTo(AssignmentStatus.UNASSIGNED);
        verify(agents).releaseCapacity(TENANT, AGENT, AgentAssignmentService.ACTOR);
        verify(eventPublisher).publishEvent(new ConversationUnassignedEvent(TENANT, CONVERSATION, AGENT));
    }

    @Test
    void unassign_conversationWithoutAgent_isRejected() {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.UNASSIGNED, null)));

        assertThatThrownBy(() -> service.unassignConversation(TENANT, CONVERSATION, null))
                .isInstanceOf(AllocationException.class).hasMessage("Conversation is not assigned");
        verify(agents, never()).releaseCapacity(any(), any(), any());
    }

    @Test
    void unassign_unknownConversation_isNotFound() {
        when(conversations.findForUpdate(TENANT, CONVERSATION)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unassignConversation(TENANT, CONVERSATION, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }
    @Test
    void unassign_withoutAnActiveHistoryRow_stillFreesCapacity() {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.ASSIGNED, AGENT)));
        when(assignments.findByTenantIdAndConversationIdAndEndedAtIsNull(TENANT, CONVERSATION))
                .thenReturn(Optional.empty());

        service.unassignConversation(TENANT, CONVERSATION, null);

        verify(agents).releaseCapacity(TENANT, AGENT, AgentAssignmentService.ACTOR);
    }

    private void givenAutomaticCapacity() {
        when(agents.claimCapacity(TENANT, AGENT, AgentAssignmentService.AUTOMATIC, AgentAssignmentService.ACTOR))
                .thenReturn(1);
    }


    private static AgentProfile agent(UUID id, int active) {
        return new AgentProfile(id, TENANT, UUID.randomUUID(), 5, active, Availability.ONLINE);
    }

    private void givenQueuedConversation(AgentProfile... eligible) {
        when(conversations.findForUpdate(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation(AssignmentStatus.QUEUED, null)));
        when(agents.lockAutoAssignable(TENANT, INBOX)).thenReturn(List.of(eligible));
    }

    @Test
    void autoAssign_picksTheLeastLoadedAgent() {
        UUID busy = UUID.randomUUID();
        givenQueuedConversation(agent(busy, 3), agent(AGENT, 1));
        givenAutomaticCapacity();

        assertThat(service.autoAssign(TENANT, CONVERSATION)).contains(AGENT);
    }

    @Test
    void autoAssign_equalLoad_goesToTheAgentAssignedLongestAgo() {
        UUID recent = UUID.randomUUID();
        givenQueuedConversation(agent(recent, 1), agent(AGENT, 1));
        Instant now = Instant.now();
        when(assignments.lastAssignments(TENANT, List.of(recent, AGENT))).thenReturn(List.of(
                new LastAssignment(recent, now), new LastAssignment(AGENT, now.minusSeconds(60))));
        givenAutomaticCapacity();

        assertThat(service.autoAssign(TENANT, CONVERSATION)).contains(AGENT);
    }

    @Test
    void autoAssign_noEligibleAgent_assignsNothing() {
        givenQueuedConversation();

        assertThat(service.autoAssign(TENANT, CONVERSATION)).isEmpty();
        verify(agents, never()).claimCapacity(any(), any(), any(), any());
    }
}
