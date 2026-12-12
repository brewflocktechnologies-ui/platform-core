package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AllocationServiceTest {

    private static final Long INBOX_ID = 1L;

    @Mock private ConversationRepository conversationRepository;
    @Mock private AgentRepository agentRepository;
    @Mock private AgentAssignmentService agentAssignmentService;
    @Mock private RoundRobinSelector roundRobinSelector;
    @Mock private OnlineStatusTracker onlineStatusTracker;

    private AllocationService service;

    @BeforeEach
    void setUp() {
        service = new AllocationService(conversationRepository, agentRepository,
                agentAssignmentService, roundRobinSelector, onlineStatusTracker);
    }

    private Agent agent(Long id) {
        Agent a = mock(Agent.class);
        lenient().when(a.getId()).thenReturn(id);
        return a;
    }

    private Conversation conversation(Long id) {
        Conversation c = mock(Conversation.class);
        lenient().when(c.getId()).thenReturn(id);
        return c;
    }

    // ---------- getAvailableAgents ----------

    @Test
    void getAvailableAgents_returnsOnlyOnlineAgents() {
        Agent online = agent(10L);
        Agent offline = agent(11L);
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(online, offline));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);
        when(onlineStatusTracker.isAgentOnline(11L, INBOX_ID)).thenReturn(false);

        List<Agent> result = service.getAvailableAgents(INBOX_ID);

        assertEquals(1, result.size());
        assertTrue(result.contains(online));
    }

    @Test
    void getAvailableAgents_returnsEmpty_whenNoAgents() {
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of());

        assertTrue(service.getAvailableAgents(INBOX_ID).isEmpty());
        verifyNoInteractions(onlineStatusTracker);
    }

    @Test
    void getAvailableAgents_returnsEmpty_whenAllOffline() {
        Agent a = agent(10L);
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(false);

        assertTrue(service.getAvailableAgents(INBOX_ID).isEmpty());
    }

    // ---------- bulkAssignConversations ----------

    @Test
    void bulkAssign_returnsNoAgentsResult_whenNobodyOnline() {
        Conversation c1 = conversation(100L);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, 5))
                .thenReturn(List.of(c1));
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of());

        BulkAssignmentResult result = service.bulkAssignConversations(INBOX_ID, 5);

        assertNotNull(result);
        verifyNoInteractions(roundRobinSelector, agentAssignmentService);
    }

    @Test
    void bulkAssign_assignsEachConversation_whenAgentSelected() {
        Agent a = agent(10L);
        Conversation c1 = conversation(100L);
        Conversation c2 = conversation(101L);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, 5))
                .thenReturn(List.of(c1, c2));
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);
        when(roundRobinSelector.selectNextAgent(eq(INBOX_ID), anyList())).thenReturn(Optional.of(a));
        when(agentAssignmentService.assignConversation(anyLong(), eq(10L), eq(INBOX_ID)))
                .thenReturn(new AssignmentResult(100L, 10L, true, "ok"));

        BulkAssignmentResult result = service.bulkAssignConversations(INBOX_ID, 5);

        assertNotNull(result);
        verify(agentAssignmentService, times(2)).assignConversation(anyLong(), eq(10L), eq(INBOX_ID));
    }

    @Test
    void bulkAssign_recordsFailure_whenSelectorReturnsEmpty() {
        Agent a = agent(10L);
        Conversation c1 = conversation(100L);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, 5))
                .thenReturn(List.of(c1));
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);
        when(roundRobinSelector.selectNextAgent(eq(INBOX_ID), anyList())).thenReturn(Optional.empty());

        BulkAssignmentResult result = service.bulkAssignConversations(INBOX_ID, 5);

        assertNotNull(result);
        verify(agentAssignmentService, never()).assignConversation(anyLong(), anyLong(), anyLong());
    }

    @Test
    void bulkAssign_continuesAfterAllocationException() {
        Agent a = agent(10L);
        Conversation c1 = conversation(100L);
        Conversation c2 = conversation(101L);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, 5))
                .thenReturn(List.of(c1, c2));
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);
        when(roundRobinSelector.selectNextAgent(eq(INBOX_ID), anyList())).thenReturn(Optional.of(a));
        doThrow(new AllocationException("boom"))
                .when(agentAssignmentService).assignConversation(100L, 10L, INBOX_ID);
        when(agentAssignmentService.assignConversation(101L, 10L, INBOX_ID))
                .thenReturn(new AssignmentResult(101L, 10L, true, "ok"));

        BulkAssignmentResult result = service.bulkAssignConversations(INBOX_ID, 5);

        assertNotNull(result);
        verify(agentAssignmentService, times(2)).assignConversation(anyLong(), eq(10L), eq(INBOX_ID));
    }

    @Test
    void bulkAssign_handlesNoUnassignedConversations() {
        Agent a = agent(10L);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, 5))
                .thenReturn(List.of());
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);

        BulkAssignmentResult result = service.bulkAssignConversations(INBOX_ID, 5);

        assertNotNull(result);
        verifyNoInteractions(roundRobinSelector, agentAssignmentService);
    }

    // ---------- getQueueStatus ----------

    @Test
    void getQueueStatus_populatesAllFields() {
        Agent a = agent(10L);
        Conversation c1 = conversation(100L);
        Conversation c2 = conversation(101L);
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of(a));
        when(onlineStatusTracker.isAgentOnline(10L, INBOX_ID)).thenReturn(true);
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, Integer.MAX_VALUE))
                .thenReturn(List.of(c1, c2));

        AllocationQueueStatus status = service.getQueueStatus(INBOX_ID);

        assertEquals(INBOX_ID, status.getInboxId());
        assertEquals(1, status.getAvailableAgents().size());
        assertEquals(2, status.getUnassignedConversations().size());
        assertEquals(2, status.getQueueLength());
    }

    @Test
    void getQueueStatus_emptyQueue() {
        when(agentRepository.findAvailableAgentsByInbox(INBOX_ID)).thenReturn(List.of());
        when(conversationRepository.findUnassignedByInbox(INBOX_ID, ConversationStatus.UNASSIGNED, Integer.MAX_VALUE))
                .thenReturn(List.of());

        AllocationQueueStatus status = service.getQueueStatus(INBOX_ID);

        assertEquals(0, status.getQueueLength());
        assertTrue(status.getAvailableAgents().isEmpty());
    }
}