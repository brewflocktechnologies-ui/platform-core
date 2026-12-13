package com.brewflock.platformservice.chat.internal;

import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes integration events to the outbox, in the same transaction as the change they describe.
 * Events carry ids only, never message text: browsers fetch the content over REST, where access is checked.
 */
@Component
class ChatEvents {
    private final ChatStore store;
    private final ObjectMapper json;

    ChatEvents(ChatStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    static String visitorChannel(UUID conversation) {
        return "chat:visitor." + conversation;
    }

    static String agentChannel(UUID agent) {
        return "chat:agent." + agent;
    }

    static String staffChannel(UUID tenant) {
        return "chat:staff." + tenant;
    }

    /** A conversation was created, assigned, unassigned or resolved. */
    void conversationChanged(UUID tenant, UUID conversation, String change, UUID agent) {
        List<String> channels = new ArrayList<>(List.of(staffChannel(tenant), visitorChannel(conversation)));
        Map<String, Object> data = new LinkedHashMap<>();
        if (agent != null) {
            channels.add(agentChannel(agent));
        }
        write(tenant, conversation, "chat.conversation." + change, data, channels);
    }

    /** INTERNAL notes are never addressed to the visitor's channel. */
    void messageCreated(UUID tenant, ChatStore.Conversation conversation, ChatStore.Message message) {
        List<String> channels = new ArrayList<>();
        UUID agent = conversation.assignedAgentId();
        channels.add(agent != null ? agentChannel(agent) : staffChannel(tenant));
        if ("PUBLIC".equals(message.visibility())) {
            channels.add(visitorChannel(conversation.id()));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messageId", message.id());
        data.put("sequenceNo", message.sequenceNo());
        data.put("senderType", message.senderType());
        data.put("visibility", message.visibility());
        write(tenant, conversation.id(), "chat.message.created", data, channels);
    }

    private void write(UUID tenant, UUID conversation, String type, Map<String, Object> data, List<String> channels) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", eventId);
        event.put("eventType", type);
        event.put("eventVersion", 1);
        event.put("tenantId", tenant);
        event.put("conversationId", conversation);
        event.put("occurredAt", Instant.now().toString());
        event.put("data", data);
        // Routing information for the consumer; removed before the event reaches a browser
        event.put("channels", channels);
        store.insertOutbox(tenant, eventId, type, conversation, json.writeValueAsString(event));
    }
}
