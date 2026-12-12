package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AllocationControllerTest {

    private static final Long CONVERSATION_ID = 1L;
    private static final Long AGENT_ID = 7L;
    private static final Long INBOX_ID = 3L;
    private static final int MAX_ASSIGNMENTS = 50;
    private static final String AGENT_NOT_FOUND = "Agent not found";

    @Mock
    private AllocationService allocationService;
    @Mock
    private AgentAssignmentService agentAssignmentService;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private OnlineStatusTracker onlineStatusTracker;

    @InjectMocks
    private AllocationController controller;

    private static <T> T bodyOf(ResponseEntity<T> response) {
        return Objects.requireNonNull(response.getBody());
    }

    private static Agent agentWithStatus(AgentStatus status) {
        Agent agent = new Agent();
        agent.setStatus(status);
        return agent;
    }

    private ResponseEntity<AllocationController.StatusUpdateResponse> updateStatus(AgentStatus newStatus) {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agentWithStatus(AgentStatus.OFFLINE)));
        return controller.updateAgentStatus(AGENT_ID, newStatus, INBOX_ID);
    }

    @Test
    void assignConversationReturnsTheAssignmentResult() throws Exception {
        AssignmentResult result = mock(AssignmentResult.class);
        when(agentAssignmentService.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID)).thenReturn(result);

        ResponseEntity<AssignmentResult> response =
                controller.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID);

        assertThat(response.getStatusCode().value()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.getBody()).isSameAs(result);
    }

    @Test
    void bulkAssignReturnsTheBulkResult() {
        BulkAssignmentResult result = mock(BulkAssignmentResult.class);
        when(allocationService.bulkAssignConversations(INBOX_ID, MAX_ASSIGNMENTS)).thenReturn(result);

        ResponseEntity<BulkAssignmentResult> response =
                controller.bulkAssignConversations(INBOX_ID, MAX_ASSIGNMENTS);

        assertThat(response.getStatusCode().value()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.getBody()).isSameAs(result);
    }

    @Test
    void availableAgentsAreWrappedWithTheInboxId() {
        List<Agent> agents = List.of(new Agent());
        when(allocationService.getAvailableAgents(INBOX_ID)).thenReturn(agents);

        ResponseEntity<AllocationController.AvailableAgentsResponse> response =
                controller.getAvailableAgents(INBOX_ID);

        assertThat(bodyOf(response).inboxId()).isEqualTo(INBOX_ID);
        assertThat(bodyOf(response).agents()).isSameAs(agents);
    }

    @Test
    void queueStatusIsReturned() {
        AllocationQueueStatus status = mock(AllocationQueueStatus.class);
        when(allocationService.getQueueStatus(INBOX_ID)).thenReturn(status);

        ResponseEntity<AllocationQueueStatus> response = controller.getQueueStatus(INBOX_ID);

        assertThat(response.getBody()).isSameAs(status);
    }

    @Test
    void updatingToOnlineSavesTheAgentAndRecordsAHeartbeat() {
        ResponseEntity<AllocationController.StatusUpdateResponse> response = updateStatus(AgentStatus.ONLINE);

        assertThat(bodyOf(response).agentId()).isEqualTo(AGENT_ID);
        assertThat(bodyOf(response).status()).isEqualTo("ONLINE");
        verify(agentRepository).save(any(Agent.class));
        verify(onlineStatusTracker).recordHeartbeat(AGENT_ID, INBOX_ID);
    }

    @Test
    void updatingToOfflineRemovesTheAgentFromPresenceTracking() {
        updateStatus(AgentStatus.OFFLINE);

        verify(onlineStatusTracker).removeAgent(AGENT_ID, INBOX_ID);
    }

    @Test
    void updatingToBusyLeavesPresenceTrackingAlone() {
        updateStatus(AgentStatus.BUSY);

        verifyNoInteractions(onlineStatusTracker);
    }

    @Test
    void updatingAnUnknownAgentFails() {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.updateAgentStatus(AGENT_ID, AgentStatus.ONLINE, INBOX_ID))
                .isInstanceOf(AllocationController.AgentNotFoundException.class)
                .hasMessage(AGENT_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(value = AgentStatus.class, names = {"ONLINE", "BUSY"})
    void heartbeatIsRecordedForAgentsThatAreNotOffline(AgentStatus status) {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agentWithStatus(status)));

        ResponseEntity<AllocationController.HeartbeatResponse> response =
                controller.agentHeartbeat(AGENT_ID, INBOX_ID);

        assertThat(bodyOf(response).agentId()).isEqualTo(AGENT_ID);
        assertThat(bodyOf(response).success()).isTrue();
        verify(onlineStatusTracker).recordHeartbeat(AGENT_ID, INBOX_ID);
    }

    @Test
    void heartbeatIsIgnoredForOfflineAgents() {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agentWithStatus(AgentStatus.OFFLINE)));

        controller.agentHeartbeat(AGENT_ID, INBOX_ID);

        verifyNoInteractions(onlineStatusTracker);
    }

    @Test
    void heartbeatForAnUnknownAgentFails() {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.agentHeartbeat(AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationController.AgentNotFoundException.class)
                .hasMessage(AGENT_NOT_FOUND);
    }

    @Test
    void allocationExceptionIsMappedToBadRequest() {
        // Mocked so the test does not depend on how AllocationException is constructed
        AllocationException failure = mock(AllocationException.class);
        when(failure.getMessage()).thenReturn("no capacity");

        ResponseEntity<AllocationController.ErrorResponse> response =
                controller.handleAllocationException(failure);

        assertThat(response.getStatusCode().value()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(bodyOf(response).error()).isEqualTo("no capacity");
    }

    @Test
    void agentNotFoundIsMappedToNotFound() {
        ResponseEntity<AllocationController.ErrorResponse> response =
                controller.handleAgentNotFound(new AllocationController.AgentNotFoundException());

        assertThat(response.getStatusCode().value()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(bodyOf(response).error()).isEqualTo(AGENT_NOT_FOUND);
    }
}