package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AllocationQueueStatusTest {

    @Test
    void constructorSetsAllFields() {
        List<Agent> agents = List.of(new Agent());
        List<Conversation> conversations = List.of(new Conversation());

        AllocationQueueStatus status = new AllocationQueueStatus(3L, agents, conversations, 1);

        assertThat(status.getInboxId()).isEqualTo(3L);
        assertThat(status.getAvailableAgents()).isSameAs(agents);
        assertThat(status.getUnassignedConversations()).isSameAs(conversations);
        assertThat(status.getQueueLength()).isEqualTo(1);
    }

    @Test
    void settersUpdateTheFields() {
        AllocationQueueStatus status = new AllocationQueueStatus();
        assertThat(status.getInboxId()).isNull();
        assertThat(status.getQueueLength()).isZero();

        List<Agent> agents = List.of(new Agent());
        List<Conversation> conversations = List.of(new Conversation());
        status.setInboxId(4L);
        status.setAvailableAgents(agents);
        status.setUnassignedConversations(conversations);
        status.setQueueLength(2);

        assertThat(status.getInboxId()).isEqualTo(4L);
        assertThat(status.getAvailableAgents()).isSameAs(agents);
        assertThat(status.getUnassignedConversations()).isSameAs(conversations);
        assertThat(status.getQueueLength()).isEqualTo(2);
    }

    @Test
    void serializesWithSnakeCaseNames() {
        String json = JsonMapper.builder().build()
                .writeValueAsString(new AllocationQueueStatus(3L, List.of(), List.of(), 0));

        assertThat(json).contains("\"inbox_id\":3", "\"available_agents\":[]",
                "\"unassigned_conversations\":[]", "\"queue_length\":0");
    }
}