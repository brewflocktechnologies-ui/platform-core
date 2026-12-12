package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ChatConversationTest {

    private static ChatConversation conversation(ConversationStatus status, AssignmentStatus assignmentStatus) {
        return new ChatConversation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status,
                assignmentStatus, null, 0, Instant.now());
    }

    @ParameterizedTest
    @CsvSource({
            "OPEN,UNASSIGNED,true",
            "PENDING,UNASSIGNED,true",
            "RESOLVED,UNASSIGNED,false",
            "CLOSED,UNASSIGNED,false",
            "OPEN,QUEUED,false",
            "OPEN,ASSIGNED,false"
    })
    void isAssignable_onlyWhenOpenOrPendingAndUnassigned(ConversationStatus status, AssignmentStatus assignmentStatus,
                                                         boolean expected) {
        assertThat(conversation(status, assignmentStatus).isAssignable()).isEqualTo(expected);
    }

    @Test
    void assignThenUnassign_changesAgentAndStatus() {
        ChatConversation conversation = conversation(ConversationStatus.OPEN, AssignmentStatus.UNASSIGNED);
        UUID agentId = UUID.randomUUID();

        conversation.assignTo(agentId, "tester");
        assertThat(conversation.getAssignedAgentId()).isEqualTo(agentId);
        assertThat(conversation.getAssignmentStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(conversation.getUpdatedBy()).isEqualTo("tester");

        conversation.unassign("tester");
        assertThat(conversation.getAssignedAgentId()).isNull();
        assertThat(conversation.getAssignmentStatus()).isEqualTo(AssignmentStatus.UNASSIGNED);
    }
}
