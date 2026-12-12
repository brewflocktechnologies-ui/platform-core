package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationTest {

    private static final LocalDateTime PAST = LocalDateTime.of(2020, 1, 1, 10, 0);

    @Test
    void gettersReturnWhatSettersStored() {
        Conversation conversation = new Conversation();

        conversation.setId(1L);
        conversation.setConversationId("conv-1");
        conversation.setInboxId(10L);
        conversation.setAgentId(7L);
        conversation.setStatus(ConversationStatus.ASSIGNED);
        conversation.setCreatedAt(PAST);
        conversation.setAssignedAt(PAST.plusMinutes(5));
        conversation.setUpdatedAt(PAST.plusMinutes(10));
        conversation.setVersion(2L);

        assertThat(conversation.getId()).isEqualTo(1L);
        assertThat(conversation.getConversationId()).isEqualTo("conv-1");
        assertThat(conversation.getInboxId()).isEqualTo(10L);
        assertThat(conversation.getAgentId()).isEqualTo(7L);
        assertThat(conversation.getStatus()).isEqualTo(ConversationStatus.ASSIGNED);
        assertThat(conversation.getCreatedAt()).isEqualTo(PAST);
        assertThat(conversation.getAssignedAt()).isEqualTo(PAST.plusMinutes(5));
        assertThat(conversation.getUpdatedAt()).isEqualTo(PAST.plusMinutes(10));
        assertThat(conversation.getVersion()).isEqualTo(2L);
    }

    @Test
    void onCreateStampsTimesAndStartsUnassigned() {
        Conversation conversation = new Conversation();
        conversation.setStatus(ConversationStatus.ASSIGNED);
        LocalDateTime before = LocalDateTime.now();

        conversation.onCreate();

        assertThat(conversation.getCreatedAt()).isAfterOrEqualTo(before);
        assertThat(conversation.getUpdatedAt()).isAfterOrEqualTo(before);
        assertThat(conversation.getStatus()).isEqualTo(ConversationStatus.UNASSIGNED);
    }

    @Test
    void onUpdateRefreshesUpdatedAtOnly() {
        Conversation conversation = new Conversation();
        conversation.setCreatedAt(PAST);
        conversation.setUpdatedAt(PAST);

        conversation.onUpdate();

        assertThat(conversation.getUpdatedAt()).isAfter(PAST);
        assertThat(conversation.getCreatedAt()).isEqualTo(PAST);
    }
}