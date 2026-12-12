package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

public class AssignmentResult {
    @JsonProperty("conversation_id")
    private Long conversationId;

    @JsonProperty("agent_id")
    private Long agentId;

    @JsonProperty("success")
    private boolean success;

    @JsonProperty("message")
    private String message;

    public AssignmentResult() {}

    public AssignmentResult(Long conversationId, Long agentId, boolean success, String message) {
        this.conversationId = conversationId;
        this.agentId = agentId;
        this.success = success;
        this.message = message;
    }

    public Long getConversationId() { return conversationId; }
    public void setConversationId(Long conversationId) { this.conversationId = conversationId; }

    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
