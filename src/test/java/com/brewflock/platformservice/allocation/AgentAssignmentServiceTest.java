package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentAssignmentServiceTest {

    private static final Long CONVERSATION_ID = 1L;
    private static final Long AGENT_ID = 7L;
    private static final Long INBOX_ID = 3L;

    @Mock
    private ConversationRepository conversationRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AgentAssignmentRepository assignmentRepository;
    @Mock
    private RateLimiter rateLimiter;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private AgentAssignmentService service;

    private Conversation unassignedConversation() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getStatus()).thenReturn(ConversationStatus.UNASSIGNED);
        when(conversationRepository.findByIdWithLock(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        return conversation;
    }

    private Agent agentWithStatus(AgentStatus status) {
        Agent agent = mock(Agent.class);
        when(agent.getStatus()).thenReturn(status);
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agent));
        return agent;
    }

    // ---------- assignConversation ----------

    @Test
    void assignsAnOnlineAgentAndMarksItBusy() {
        Conversation conversation = unassignedConversation();
        Agent agent = agentWithStatus(AgentStatus.ONLINE);
        when(rateLimiter.isRateLimited(AGENT_ID)).thenReturn(false);

        AssignmentResult result = service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getConversationId()).isEqualTo(CONVERSATION_ID);
        assertThat(result.getAgentId()).isEqualTo(AGENT_ID);
        assertThat(result.getMessage()).isEqualTo("Successfully assigned");

        verify(conversation).setAgentId(AGENT_ID);
        verify(conversation).setStatus(ConversationStatus.ASSIGNED);
        verify(conversation).setAssignedAt(any(LocalDateTime.class));
        verify(conversationRepository).save(conversation);

        ArgumentCaptor<AgentAssignment> assignment = ArgumentCaptor.forClass(AgentAssignment.class);
        verify(assignmentRepository).save(assignment.capture());
        assertThat(assignment.getValue().getAgentId()).isEqualTo(AGENT_ID);
        assertThat(assignment.getValue().getConversationId()).isEqualTo(CONVERSATION_ID);
        assertThat(assignment.getValue().getInboxId()).isEqualTo(INBOX_ID);

        verify(agent).setStatus(AgentStatus.BUSY);
        verify(agent).setLastActivityAt(any(LocalDateTime.class));
        verify(agentRepository).save(agent);
        verify(rateLimiter).recordAssignment(AGENT_ID);

        ArgumentCaptor<ConversationAssignedEvent> event = ArgumentCaptor.forClass(ConversationAssignedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().getConversationId()).isEqualTo(CONVERSATION_ID);
        assertThat(event.getValue().getAgentId()).isEqualTo(AGENT_ID);
        assertThat(event.getValue().getInboxId()).isEqualTo(INBOX_ID);
    }

    @Test
    void assigningToABusyAgentDoesNotChangeItsStatus() {
        unassignedConversation();
        Agent agent = agentWithStatus(AgentStatus.BUSY);
        when(rateLimiter.isRateLimited(AGENT_ID)).thenReturn(false);

        AssignmentResult result = service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID);

        assertThat(result.isSuccess()).isTrue();
        verify(agent, never()).setStatus(any(AgentStatus.class));
        verify(agentRepository, never()).save(any(Agent.class));
        verify(rateLimiter).recordAssignment(AGENT_ID);
    }

    @Test
    void failsWhenTheConversationDoesNotExist() {
        when(conversationRepository.findByIdWithLock(CONVERSATION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Conversation not found: 1");

        verifyNoInteractions(agentRepository, assignmentRepository, rateLimiter, eventPublisher);
    }

    @Test
    void failsWhenTheConversationIsAlreadyAssigned() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getStatus()).thenReturn(ConversationStatus.ASSIGNED);
        when(conversationRepository.findByIdWithLock(CONVERSATION_ID)).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Conversation already assigned or not in unassigned state");

        verifyNoInteractions(agentRepository, eventPublisher);
    }

    @Test
    void failsWhenTheAgentDoesNotExist() {
        unassignedConversation();
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Agent not found: 7");

        verifyNoInteractions(rateLimiter, eventPublisher);
    }

    @Test
    void failsWhenTheAgentIsOffline() {
        unassignedConversation();
        agentWithStatus(AgentStatus.OFFLINE);

        assertThatThrownBy(() -> service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Agent is offline: 7");

        verifyNoInteractions(rateLimiter, eventPublisher);
    }

    @Test
    void failsWhenTheAgentIsRateLimited() {
        unassignedConversation();
        agentWithStatus(AgentStatus.ONLINE);
        when(rateLimiter.isRateLimited(AGENT_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.assignConversation(CONVERSATION_ID, AGENT_ID, INBOX_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Agent rate limit exceeded: 7");

        verify(conversationRepository, never()).save(any(Conversation.class));
        verify(assignmentRepository, never()).save(any(AgentAssignment.class));
        verifyNoInteractions(eventPublisher);
    }

    // ---------- unassignConversation ----------

    @Test
    void unassignClosesTheOpenAssignmentAndResetsTheConversation() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getAgentId()).thenReturn(AGENT_ID);
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        AgentAssignment open = new AgentAssignment();
        when(assignmentRepository.findByConversationIdAndUnassignedAtIsNull(CONVERSATION_ID))
                .thenReturn(Optional.of(open));

        service.unassignConversation(CONVERSATION_ID);

        assertThat(open.getUnassignedAt()).isNotNull();
        verify(assignmentRepository).save(open);
        verify(conversation).setAgentId(null);
        verify(conversation).setStatus(ConversationStatus.UNASSIGNED);
        verify(conversationRepository).save(conversation);

        ArgumentCaptor<ConversationUnassignedEvent> event =
                ArgumentCaptor.forClass(ConversationUnassignedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().getConversationId()).isEqualTo(CONVERSATION_ID);
    }

    @Test
    void unassignStillWorksWhenThereIsNoOpenAssignmentRecord() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getAgentId()).thenReturn(AGENT_ID);
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(assignmentRepository.findByConversationIdAndUnassignedAtIsNull(CONVERSATION_ID))
                .thenReturn(Optional.empty());

        service.unassignConversation(CONVERSATION_ID);

        verify(assignmentRepository, never()).save(any(AgentAssignment.class));
        verify(conversation).setStatus(ConversationStatus.UNASSIGNED);
        verify(conversationRepository).save(conversation);
    }

    @Test
    void unassignFailsWhenTheConversationDoesNotExist() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unassignConversation(CONVERSATION_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Conversation not found: 1");

        verifyNoInteractions(assignmentRepository, eventPublisher);
    }

    @Test
    void unassignFailsWhenTheConversationHasNoAgent() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getAgentId()).thenReturn(null);
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> service.unassignConversation(CONVERSATION_ID))
                .isInstanceOf(AllocationException.class)
                .hasMessage("Conversation is not assigned");

        verifyNoInteractions(assignmentRepository, eventPublisher);
    }
}