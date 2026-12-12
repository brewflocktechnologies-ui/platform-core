package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AgentAssignmentTest {

    @Test
    void fullConstructorSetsAllFields() {
        LocalDateTime created = LocalDateTime.of(2026, 12, 7, 10, 0);
        LocalDateTime unassigned = created.plusHours(1);

        AgentAssignment assignment = new AgentAssignment(1L, 7L, 9L, 3L, created, unassigned);

        assertThat(assignment.getId()).isEqualTo(1L);
        assertThat(assignment.getAgentId()).isEqualTo(7L);
        assertThat(assignment.getConversationId()).isEqualTo(9L);
        assertThat(assignment.getInboxId()).isEqualTo(3L);
        assertThat(assignment.getCreatedAt()).isEqualTo(created);
        assertThat(assignment.getUnassignedAt()).isEqualTo(unassigned);
    }

    @Test
    void settersUpdateTheFields() {
        AgentAssignment assignment = new AgentAssignment();
        assertThat(assignment.getId()).isNull();
        assertThat(assignment.getUnassignedAt()).isNull();

        LocalDateTime now = LocalDateTime.now();
        assignment.setId(2L);
        assignment.setAgentId(8L);
        assignment.setConversationId(10L);
        assignment.setInboxId(4L);
        assignment.setCreatedAt(now);
        assignment.setUnassignedAt(now.plusMinutes(5));

        assertThat(assignment.getId()).isEqualTo(2L);
        assertThat(assignment.getAgentId()).isEqualTo(8L);
        assertThat(assignment.getConversationId()).isEqualTo(10L);
        assertThat(assignment.getInboxId()).isEqualTo(4L);
        assertThat(assignment.getCreatedAt()).isEqualTo(now);
        assertThat(assignment.getUnassignedAt()).isEqualTo(now.plusMinutes(5));
    }

    @Test
    void onCreateStampsTheCreationTime() {
        AgentAssignment assignment = new AgentAssignment();
        LocalDateTime before = LocalDateTime.now();

        assignment.onCreate();

        assertThat(assignment.getCreatedAt()).isNotNull().isAfterOrEqualTo(before);
    }
}