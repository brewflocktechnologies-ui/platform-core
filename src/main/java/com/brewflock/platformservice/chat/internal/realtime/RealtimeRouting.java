package com.brewflock.platformservice.chat.internal.realtime;

import com.brewflock.platformservice.chat.internal.realtime.Centrifugo.Publication;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Who hears of which event: the table of the contract, section 6. */
public final class RealtimeRouting {

    private RealtimeRouting() {
    }

    public static String contactChannel(UUID tenantId, UUID contactId) {
        return "chat:tenant:" + tenantId + ":contact:" + contactId;
    }

    public static String agentChannel(UUID tenantId, UUID userId) {
        return "chat:tenant:" + tenantId + ":agent:" + userId;
    }

    static String inboxChannel(UUID tenantId, UUID inboxId) {
        return "chat:tenant:" + tenantId + ":inbox:" + inboxId;
    }

    /** The agent first: a client that drops a second copy of an event keeps the more telling one. */
    public static List<Publication> route(JsonNode event) {
        String type = event.path("eventType").asString();
        JsonNode data = event.path("data");
        UUID tenant = UUID.fromString(event.path("tenantId").asString());
        UUID contact = id(data, "contactId");
        UUID agent = id(data, "agentUserId");
        UUID inbox = id(data, "inboxId");
        UUID from = id(data, "fromInboxId");

        // A receipt goes to the other side of whoever moved the cursor, and to nobody else
        if (type.equals("receipt.updated")) {
            boolean byCustomer = data.path("by").asString().equals("customer");
            String channel = byCustomer ? (agent == null ? null : agentChannel(tenant, agent))
                    : (contact == null ? null : contactChannel(tenant, contact));
            return channel == null ? List.of() : List.of(new Publication(channel, payload(event, type)));
        }

        String toCustomer = switch (type) {
            case "message.created" -> "message.created";
            case "conversation.created", "queue.entry.created", "assignment.accepted", "conversation.transferred",
                 "conversation.closed" -> "conversation.updated";
            default -> null;
        };
        boolean toAgent = !type.equals("conversation.created") && !type.equals("queue.entry.created");
        boolean toInbox = !type.equals("message.created") && !type.equals("assignment.released");

        var publications = new ArrayList<Publication>();
        if (toAgent && agent != null) {
            publications.add(new Publication(agentChannel(tenant, agent), payload(event, type)));
        }
        if (toCustomer != null && contact != null) {
            publications.add(new Publication(contactChannel(tenant, contact), payload(event, toCustomer)));
        }
        if (toInbox) {
            if (from != null) {
                publications.add(new Publication(inboxChannel(tenant, from), payload(event, "queue.changed")));
            }
            if (inbox != null) {
                publications.add(new Publication(inboxChannel(tenant, inbox), payload(event, "queue.changed")));
            }
        }
        return publications;
    }

    private static UUID id(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? UUID.fromString(value.asString()) : null;
    }

    // Identifiers only; a field without a value is left out
    private static Map<String, Object> payload(JsonNode event, String type) {
        JsonNode data = event.path("data");
        var payload = new LinkedHashMap<String, Object>();
        payload.put("eventId", event.path("eventId").asString());
        payload.put("type", type);
        var fields = type.equals("receipt.updated") ? new String[] {"conversationId", "seq", "kind"}
                : new String[] {"conversationId", "seq", "messageId", "inboxId", "assignmentId"};
        for (String field : fields) {
            JsonNode value = data.path(field);
            if (value.isString()) {
                payload.put(field, value.asString());
            } else if (value.isNumber()) {
                payload.put(field, value.asLong());
            }
        }
        return payload;
    }
}
