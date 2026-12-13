package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.allocation.AllocationService;
import com.brewflock.platformservice.allocation.Availability;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatControllersTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();

    private final ConversationService conversations = mock(ConversationService.class);
    private final AllocationService allocation = mock(AllocationService.class);
    private final AgentAssignmentService assignments = mock(AgentAssignmentService.class);
    private final RealtimeTokens tokens = mock(RealtimeTokens.class);
    private final AgentController agents = new AgentController(new ChatProperties(true, "", "", "", "", ""),
            conversations, allocation, assignments, tokens);
    private final VisitorController visitors = new VisitorController(conversations, tokens);

    @Test
    void agentCommandsActAsTheAgentInTheHeader() {
        UUID clientId = UUID.randomUUID();

        agents.me(TENANT, AGENT.toString());
        agents.status(TENANT, AGENT.toString(), new AgentController.StatusRequest(Availability.ONLINE));
        agents.claim(TENANT, AGENT.toString(), ID);
        agents.send(TENANT, AGENT.toString(), ID, new AgentController.SendRequest("hi", clientId, null));

        verify(conversations, atLeastOnce()).agent(TENANT, AGENT);
        verify(allocation).updateAvailability(TENANT, AGENT, Availability.ONLINE);
        verify(assignments).assignConversation(TENANT, ID, AGENT);
        verify(conversations).agentSend(TENANT, AGENT, ID, "hi", clientId, "PUBLIC");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "not-a-uuid")
    void aMissingOrMalformedAgentIsRefused(String header) {
        assertThatThrownBy(() -> agents.me(TENANT, header)).isInstanceOf(ChatForbiddenException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void aMissingVisitorTokenIsRefused(String token) {
        assertThatThrownBy(() -> visitors.conversation(TENANT, ID, token)).isInstanceOf(ChatForbiddenException.class);
    }

    @Test
    void aRealtimeTokenIsSignedOnlyForTheOwnedConversation() {
        when(tokens.sign(anyString(), anyList())).thenReturn("signed");

        visitors.realtimeToken(TENANT, ID, "token");

        verify(conversations).visitorConversation(TENANT, "token", ID);
    }
}
