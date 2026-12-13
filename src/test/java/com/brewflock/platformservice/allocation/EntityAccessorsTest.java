package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EntityAccessorsTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    @Test
    void entitiesReturnWhatTheyWereGiven() {
        Instant now = Instant.now();
        AgentProfile agent = new AgentProfile(OTHER, TENANT, OTHER, 5, 1, Availability.AWAY);
        ConversationAssignment assignment = new ConversationAssignment(TENANT, OTHER, OTHER, now, "tester");
        ChatConversation conversation = new ChatConversation(OTHER, TENANT, OTHER, ConversationStatus.OPEN,
                AssignmentStatus.UNASSIGNED, null, 2, now);
        InboxAgent member = new InboxAgent();

        assertThat(agent.getTenantId()).isEqualTo(TENANT);
        assertThat(agent.getUserId()).isEqualTo(OTHER);
        assertThat(agent.getVersion()).isZero();
        assertThat(agent.getUpdatedBy()).isNull();
        assertThat(assignment.getId()).isNull();
        assertThat(assignment.getTenantId()).isEqualTo(TENANT);
        assertThat(assignment.getConversationId()).isEqualTo(OTHER);
        assertThat(assignment.getReason()).isNull();
        assertThat(assignment.getCreatedBy()).isEqualTo("tester");
        assertThat(assignment.getUpdatedBy()).isEqualTo("tester");
        assertThat(conversation.getVersion()).isZero();
        assertThat(conversation.getPriority()).isEqualTo(2);
        assertThat(member.getId()).isNull();
        assertThat(member.getTenantId()).isNull();
        assertThat(member.getInboxId()).isNull();
        assertThat(member.getAgentId()).isNull();
    }

    @Test
    void aLostRaceIsReportedAsAConflict() {
        var response = new AllocationController(null, null)
                .handleConflict(new DataIntegrityViolationException("uq_chat_active_assignment"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
    }
}
