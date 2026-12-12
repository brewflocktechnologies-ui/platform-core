package com.brewflock.platformservice.allocation;

import com.brewflock.platformservice.tenant.TenantSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AllocationServiceTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID INBOX = UUID.randomUUID();
    // Fixed ids so the tie-break on id is predictable: A sorts before B
    private static final UUID AGENT_A = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000000");
    private static final UUID AGENT_B = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000000");

    @Mock
    private ChatConversationRepository conversations;
    @Mock
    private AgentProfileRepository agents;
    @Mock
    private AgentAssignmentService agentAssignmentService;
    @Mock
    private TenantSession tenantSession;
    @InjectMocks
    private AllocationService service;

    private static AgentProfile agent(UUID id, int active, int max) {
        return new AgentProfile(id, TENANT, UUID.randomUUID(), max, active, Availability.ONLINE);
    }

    private static List<ChatConversation> waiting(int count) {
        List<ChatConversation> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new ChatConversation(UUID.randomUUID(), TENANT, INBOX, ConversationStatus.OPEN,
                    AssignmentStatus.UNASSIGNED, null, 0, Instant.now()));
        }
        return list;
    }

    private void givenWaiting(List<ChatConversation> list) {
        when(conversations.lockAssignable(TENANT, INBOX, Limit.of(10))).thenReturn(list);
    }

    @Test
    void bulkAssign_givesEachConversationToTheLeastLoadedAgent() {
        List<ChatConversation> list = waiting(3);
        givenWaiting(list);
        when(agents.lockAutoAssignable(TENANT, INBOX)).thenReturn(List.of(agent(AGENT_A, 0, 5), agent(AGENT_B, 1, 5)));
        when(agentAssignmentService.tryAssign(any(), any(), eq(AgentAssignmentService.AUTOMATIC))).thenReturn(true);

        BulkAssignmentResult result = service.bulkAssignConversations(TENANT, INBOX, 10);

        assertThat(result.assignedCount()).isEqualTo(3);
        assertThat(result.totalConversations()).isEqualTo(3);
        verify(tenantSession).apply(TENANT);
        // A has 0 and B has 1: the first goes to A; then both have 1 and the id breaks the tie for A; the third goes to B
        verify(agentAssignmentService).tryAssign(list.get(0), AGENT_A, AgentAssignmentService.AUTOMATIC);
        verify(agentAssignmentService).tryAssign(list.get(1), AGENT_A, AgentAssignmentService.AUTOMATIC);
        verify(agentAssignmentService).tryAssign(list.get(2), AGENT_B, AgentAssignmentService.AUTOMATIC);
    }

    @Test
    void bulkAssign_stopsWhenCapacityRunsOut() {
        givenWaiting(waiting(4));
        when(agents.lockAutoAssignable(TENANT, INBOX)).thenReturn(List.of(agent(AGENT_A, 3, 5)));
        when(agentAssignmentService.tryAssign(any(), any(), any())).thenReturn(true);

        BulkAssignmentResult result = service.bulkAssignConversations(TENANT, INBOX, 10);

        assertThat(result.assignedCount()).isEqualTo(2);
        assertThat(result.totalConversations()).isEqualTo(4);
        verify(agentAssignmentService, times(2)).tryAssign(any(), eq(AGENT_A), any());
    }

    @Test
    void bulkAssign_dropsAnAgentTheDatabaseRefusesAndUsesTheNext() {
        givenWaiting(waiting(2));
        when(agents.lockAutoAssignable(TENANT, INBOX)).thenReturn(List.of(agent(AGENT_A, 0, 5), agent(AGENT_B, 1, 5)));
        when(agentAssignmentService.tryAssign(any(), eq(AGENT_A), any())).thenReturn(false);
        when(agentAssignmentService.tryAssign(any(), eq(AGENT_B), any())).thenReturn(true);

        BulkAssignmentResult result = service.bulkAssignConversations(TENANT, INBOX, 10);

        assertThat(result.assignedCount()).isEqualTo(2);
        verify(agentAssignmentService, times(1)).tryAssign(any(), eq(AGENT_A), any());
        verify(agentAssignmentService, times(2)).tryAssign(any(), eq(AGENT_B), any());
    }


    @Test
    void bulkAssign_emptyQueue_doesNotLookAtAgents() {
        givenWaiting(List.of());

        BulkAssignmentResult result = service.bulkAssignConversations(TENANT, INBOX, 10);

        assertThat(result.message()).isEqualTo("Assigned 0 of 0");
        verifyNoInteractions(agents, agentAssignmentService);
    }
    @Test
    void bulkAssign_noAgents_reportsNothingAssigned() {
        givenWaiting(waiting(2));
        when(agents.lockAutoAssignable(TENANT, INBOX)).thenReturn(List.of());

        BulkAssignmentResult result = service.bulkAssignConversations(TENANT, INBOX, 10);

        assertThat(result.assignedCount()).isZero();
        assertThat(result.totalConversations()).isEqualTo(2);
        assertThat(result.message()).isEqualTo("No available agents");
        verify(agentAssignmentService, never()).tryAssign(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101})
    void bulkAssign_rejectsLimitOutOfRange(int limit) {
        assertThatThrownBy(() -> service.bulkAssignConversations(TENANT, INBOX, limit))
                .isInstanceOf(AllocationException.class);
        verifyNoInteractions(conversations, agents, tenantSession);
    }

    @Test
    void getAvailableAgents_returnsViews() {
        when(agents.findAutoAssignable(TENANT, INBOX)).thenReturn(List.of(agent(AGENT_A, 2, 5)));

        List<AgentView> views = service.getAvailableAgents(TENANT, INBOX);

        verify(tenantSession).apply(TENANT);
        assertThat(views).hasSize(1);
        assertThat(views.get(0).id()).isEqualTo(AGENT_A);
        assertThat(views.get(0).activeCount()).isEqualTo(2);
        assertThat(views.get(0).maxActive()).isEqualTo(5);
    }

    @Test
    void getQueueStatus_listsPreviewAndReportsTotal() {
        when(agents.findAutoAssignable(TENANT, INBOX)).thenReturn(List.of(agent(AGENT_A, 0, 5)));
        when(conversations.findAssignable(TENANT, INBOX, Limit.of(AllocationService.QUEUE_PREVIEW))).thenReturn(waiting(2));
        when(conversations.countAssignable(TENANT, INBOX)).thenReturn(250L);

        AllocationQueueStatus status = service.getQueueStatus(TENANT, INBOX);

        verify(tenantSession).apply(TENANT);
        assertThat(status.inboxId()).isEqualTo(INBOX);
        assertThat(status.availableAgents()).hasSize(1);
        assertThat(status.unassignedConversations()).hasSize(2);
        assertThat(status.queueLength()).isEqualTo(250L);
    }

    @Test
    void updateAvailability_unknownAgent_isNotFound() {
        when(agents.updateAvailability(TENANT, AGENT_A, Availability.AWAY, AgentAssignmentService.ACTOR)).thenReturn(0);

        assertThatThrownBy(() -> service.updateAvailability(TENANT, AGENT_A, Availability.AWAY))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateAvailability_knownAgent_succeeds() {
        when(agents.updateAvailability(TENANT, AGENT_A, Availability.AWAY, AgentAssignmentService.ACTOR)).thenReturn(1);

        service.updateAvailability(TENANT, AGENT_A, Availability.AWAY);

        verify(tenantSession).apply(TENANT);
    }
}
