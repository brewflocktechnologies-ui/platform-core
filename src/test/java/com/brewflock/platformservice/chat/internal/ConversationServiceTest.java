package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AgentAssignmentService;
import com.brewflock.platformservice.allocation.AllocationException;
import com.brewflock.platformservice.tenant.TenantSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConversationServiceTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID CLIENT_ID = UUID.randomUUID();

    private final ChatStore store = mock(ChatStore.class);
    private final ConversationService service = new ConversationService(store, mock(ChatEvents.class),
            mock(TenantSession.class), mock(AgentAssignmentService.class));

    private static ChatStore.Conversation conversation(String status) {
        return new ChatStore.Conversation(CONVERSATION, UUID.randomUUID(), UUID.randomUUID(), "Ana", status,
                "ASSIGNED", AGENT, 0, Instant.now());
    }

    private static ChatStore.Message message(String senderType, UUID sender) {
        return new ChatStore.Message(UUID.randomUUID(), 1, CLIENT_ID, senderType, sender, "PUBLIC", "hi", Instant.now());
    }

    private ChatStore.Message send() {
        return service.agentSend(TENANT, AGENT, CONVERSATION, "hi", CLIENT_ID, "PUBLIC");
    }

    @Test
    void anAgentSeesTheirAssignedConversations() {
        ChatStore.Conversation mine = conversation("OPEN");
        when(store.findAgent(TENANT, AGENT)).thenReturn(Optional.of(new ChatStore.Agent(AGENT, "ONLINE", 1, 5)));
        when(store.findAssignedTo(TENANT, AGENT, 10)).thenReturn(List.of(mine));

        assertThat(service.assigned(TENANT, AGENT, 10)).containsExactly(mine);
    }

    @Test
    void historyIsRefusedToAnAgentOutsideTheInbox() {
        when(store.findConversation(TENANT, CONVERSATION)).thenReturn(Optional.of(conversation("OPEN")));

        assertThatThrownBy(() -> service.agentHistory(TENANT, AGENT, CONVERSATION, 0, 10))
                .isInstanceOf(ChatForbiddenException.class);
    }

    @ParameterizedTest
    @CsvSource({"CUSTOMER,true", "AGENT,false"})
    void aClientMessageIdOfAnotherSenderIsRejected(String senderType, boolean sameSender) {
        when(store.lockConversation(TENANT, CONVERSATION)).thenReturn(Optional.of(conversation("OPEN")));
        when(store.findByClientId(TENANT, CONVERSATION, CLIENT_ID))
                .thenReturn(Optional.of(message(senderType, sameSender ? AGENT : UUID.randomUUID())));

        assertThatThrownBy(this::send).isInstanceOf(AllocationException.class).hasMessageContaining("already used");
    }

    @Test
    void aPendingConversationStillAcceptsMessagesAndAClosedOneDoesNot() {
        when(store.lockConversation(TENANT, CONVERSATION))
                .thenReturn(Optional.of(conversation("PENDING")), Optional.of(conversation("CLOSED")));
        when(store.insertMessage(any(), any(), any(), any(), any(), any(), any())).thenReturn(message("AGENT", AGENT));

        assertThat(send().content()).isEqualTo("hi");
        assertThatThrownBy(this::send).hasMessage("Conversation is closed");
    }
}
