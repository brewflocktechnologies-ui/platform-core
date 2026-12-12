package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AssignmentResultTest {

    @Test
    void constructorSetsAllFields() {
        AssignmentResult result = new AssignmentResult(1L, 7L, true, "assigned");

        assertThat(result.getConversationId()).isEqualTo(1L);
        assertThat(result.getAgentId()).isEqualTo(7L);
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getMessage()).isEqualTo("assigned");
    }

    @Test
    void settersUpdateTheFields() {
        AssignmentResult result = new AssignmentResult();
        assertThat(result.getConversationId()).isNull();
        assertThat(result.isSuccess()).isFalse();

        result.setConversationId(2L);
        result.setAgentId(8L);
        result.setSuccess(true);
        result.setMessage("done");

        assertThat(result.getConversationId()).isEqualTo(2L);
        assertThat(result.getAgentId()).isEqualTo(8L);
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getMessage()).isEqualTo("done");
    }

    @Test
    void serializesWithSnakeCaseNames() {
        String json = JsonMapper.builder().build()
                .writeValueAsString(new AssignmentResult(1L, 7L, true, "ok"));

        assertThat(json).contains("\"conversation_id\":1", "\"agent_id\":7", "\"success\":true", "\"message\":\"ok\"");
    }
}