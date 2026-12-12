package com.brewflock.platformservice.allocation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class BulkAssignmentResultTest {

    @Test
    void constructorSetsAllFields() {
        BulkAssignmentResult result = new BulkAssignmentResult(3L, 5L, "3 of 5 assigned");

        assertThat(result.getAssignedCount()).isEqualTo(3L);
        assertThat(result.getTotalConversations()).isEqualTo(5L);
        assertThat(result.getMessage()).isEqualTo("3 of 5 assigned");
    }

    @Test
    void settersUpdateTheFields() {
        BulkAssignmentResult result = new BulkAssignmentResult();
        assertThat(result.getAssignedCount()).isZero();

        result.setAssignedCount(4L);
        result.setTotalConversations(9L);
        result.setMessage("partial");

        assertThat(result.getAssignedCount()).isEqualTo(4L);
        assertThat(result.getTotalConversations()).isEqualTo(9L);
        assertThat(result.getMessage()).isEqualTo("partial");
    }

    @Test
    void serializesWithSnakeCaseNames() {
        String json = JsonMapper.builder().build()
                .writeValueAsString(new BulkAssignmentResult(3L, 5L, "ok"));

        assertThat(json).contains("\"assigned_count\":3", "\"total_conversations\":5", "\"message\":\"ok\"");
    }
}