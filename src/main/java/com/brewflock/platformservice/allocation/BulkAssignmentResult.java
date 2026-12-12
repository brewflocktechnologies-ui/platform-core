package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

public class BulkAssignmentResult {
    @JsonProperty("assigned_count")
    private long assignedCount;

    @JsonProperty("total_conversations")
    private long totalConversations;

    @JsonProperty("message")
    private String message;

    public BulkAssignmentResult() {}

    public BulkAssignmentResult(long assignedCount, long totalConversations, String message) {
        this.assignedCount = assignedCount;
        this.totalConversations = totalConversations;
        this.message = message;
    }

    public long getAssignedCount() { return assignedCount; }
    public void setAssignedCount(long assignedCount) { this.assignedCount = assignedCount; }

    public long getTotalConversations() { return totalConversations; }
    public void setTotalConversations(long totalConversations) { this.totalConversations = totalConversations; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
