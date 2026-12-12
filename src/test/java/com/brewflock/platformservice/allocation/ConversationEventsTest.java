package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationEventsTest {

    @Test
    void assignedEventWithoutSourceUsesTheConversationIdAsSource() {
        ConversationAssignedEvent event = new ConversationAssignedEvent(1L, 7L, 3L);

        assertThat(event.getConversationId()).isEqualTo(1L);
        assertThat(event.getAgentId()).isEqualTo(7L);
        assertThat(event.getInboxId()).isEqualTo(3L);
        assertThat(event.getSource()).isEqualTo(1L);
    }

    @Test
    void assignedEventKeepsAnExplicitSource() {
        Object source = new Object();

        ConversationAssignedEvent event = new ConversationAssignedEvent(source, 1L, 7L, 3L);

        assertThat(event.getSource()).isSameAs(source);
        assertThat(event.getConversationId()).isEqualTo(1L);
        assertThat(event.getAgentId()).isEqualTo(7L);
        assertThat(event.getInboxId()).isEqualTo(3L);
    }

    @Test
    void unassignedEventWithoutSourceUsesTheConversationIdAsSource() {
        ConversationUnassignedEvent event = new ConversationUnassignedEvent(5L);

        assertThat(event.getConversationId()).isEqualTo(5L);
        assertThat(event.getSource()).isEqualTo(5L);
    }

    @Test
    void unassignedEventKeepsAnExplicitSource() {
        Object source = new Object();

        ConversationUnassignedEvent event = new ConversationUnassignedEvent(source, 5L);

        assertThat(event.getSource()).isSameAs(source);
        assertThat(event.getConversationId()).isEqualTo(5L);
    }
}