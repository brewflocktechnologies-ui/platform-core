package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AgentTest {

    private static final LocalDateTime PAST = LocalDateTime.of(2020, 1, 1, 10, 0);

    @Test
    void gettersReturnWhatSettersStored() {
        Agent agent = new Agent();

        agent.setId(1L);
        agent.setAgentId("agent-1");
        agent.setName("Asha");
        agent.setInboxId(10L);
        agent.setStatus(AgentStatus.BUSY);
        agent.setLastActivityAt(PAST);
        agent.setCreatedAt(PAST.minusDays(1));
        agent.setUpdatedAt(PAST.plusHours(1));
        agent.setVersion(3L);

        assertThat(agent.getId()).isEqualTo(1L);
        assertThat(agent.getAgentId()).isEqualTo("agent-1");
        assertThat(agent.getName()).isEqualTo("Asha");
        assertThat(agent.getInboxId()).isEqualTo(10L);
        assertThat(agent.getStatus()).isEqualTo(AgentStatus.BUSY);
        assertThat(agent.getLastActivityAt()).isEqualTo(PAST);
        assertThat(agent.getCreatedAt()).isEqualTo(PAST.minusDays(1));
        assertThat(agent.getUpdatedAt()).isEqualTo(PAST.plusHours(1));
        assertThat(agent.getVersion()).isEqualTo(3L);
    }

    @Test
    void onCreateStampsTimesAndStartsOffline() {
        Agent agent = new Agent();
        agent.setStatus(AgentStatus.ONLINE);
        LocalDateTime before = LocalDateTime.now();

        agent.onCreate();

        assertThat(agent.getCreatedAt()).isAfterOrEqualTo(before);
        assertThat(agent.getUpdatedAt()).isAfterOrEqualTo(before);
        assertThat(agent.getStatus()).isEqualTo(AgentStatus.OFFLINE);
    }

    @Test
    void onUpdateRefreshesUpdatedAtOnly() {
        Agent agent = new Agent();
        agent.setCreatedAt(PAST);
        agent.setUpdatedAt(PAST);

        agent.onUpdate();

        assertThat(agent.getUpdatedAt()).isAfter(PAST);
        assertThat(agent.getCreatedAt()).isEqualTo(PAST);
    }
}