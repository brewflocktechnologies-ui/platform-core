package com.brewflock.platformservice.chat.internal;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AgentControllerTest {

    @Test
    void theRequestedListLimitIsKeptBetweenOneAndOneHundred() {
        var conversations = mock(ConversationService.class);
        var controller = new AgentController(new ChatProperties(true, "", "", "", "", ""), conversations,
                null, null, null);
        UUID tenant = UUID.randomUUID();
        UUID agent = UUID.randomUUID();

        controller.queue(tenant, agent.toString(), 5000);
        controller.assigned(tenant, agent.toString(), 0);

        verify(conversations).queue(tenant, agent, 100);
        verify(conversations).assigned(tenant, agent, 1);
    }

    @Test
    void theAgentHeaderIsRefusedUnlessLocalIdentitiesAreSwitchedOn() {
        var off = new ChatProperties(false, "", "", "", "", "");
        var controller = new AgentController(off, null, null, null, null);
        String agent = UUID.randomUUID().toString();

        UUID tenant = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();

        assertThatThrownBy(() -> controller.me(tenant, agent))
                .isInstanceOf(ChatForbiddenException.class);
        assertThatThrownBy(() -> controller.claim(tenant, agent, conversation))
                .isInstanceOf(ChatForbiddenException.class);
    }
}
