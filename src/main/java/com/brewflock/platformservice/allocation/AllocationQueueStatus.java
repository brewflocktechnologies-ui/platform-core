package com.brewflock.platformservice.allocation;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public class AllocationQueueStatus {
    @JsonProperty("inbox_id")
    private Long inboxId;

    @JsonProperty("available_agents")
    private List<Agent> availableAgents;

    @JsonProperty("unassigned_conversations")
    private List<Conversation> unassignedConversations;

    @JsonProperty("queue_length")
    private int queueLength;

    public AllocationQueueStatus() {}

    public AllocationQueueStatus(Long inboxId, List<Agent> availableAgents, List<Conversation> unassignedConversations, int queueLength) {
        this.inboxId = inboxId;
        this.availableAgents = availableAgents;
        this.unassignedConversations = unassignedConversations;
        this.queueLength = queueLength;
    }

    public Long getInboxId() { return inboxId; }
    public void setInboxId(Long inboxId) { this.inboxId = inboxId; }

    public List<Agent> getAvailableAgents() { return availableAgents; }
    public void setAvailableAgents(List<Agent> availableAgents) { this.availableAgents = availableAgents; }

    public List<Conversation> getUnassignedConversations() { return unassignedConversations; }
    public void setUnassignedConversations(List<Conversation> unassignedConversations) { this.unassignedConversations = unassignedConversations; }

    public int getQueueLength() { return queueLength; }
    public void setQueueLength(int queueLength) { this.queueLength = queueLength; }
}
