package com.brewflock.platformservice.chat.internal.realtime;

import com.brewflock.platformservice.chat.internal.realtime.Centrifugo.Publication;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Who hears of which event: receipts go to the other side of whoever moved the cursor, and to no one else. */
class RealtimeRoutingTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();
    private static final UUID INBOX = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static List<Publication> route(String type, String kind, String by, UUID agent) {
        String data = "{\"conversationId\":\"" + CONVERSATION + "\",\"inboxId\":\"" + INBOX + "\",\"contactId\":\""
                + CONTACT + "\",\"agentUserId\":" + (agent == null ? "null" : "\"" + agent + "\"")
                + ",\"assignmentId\":\"" + UUID.randomUUID() + "\",\"queueEntryId\":null,\"fromInboxId\":null,"
                + "\"messageId\":null,\"seq\":4,\"kind\":" + (kind == null ? "null" : "\"" + kind + "\"")
                + ",\"by\":" + (by == null ? "null" : "\"" + by + "\"") + "}";
        return RealtimeRouting.route(JSON.readTree("{\"eventId\":\"e1\",\"eventType\":\"" + type + "\",\"tenantId\":\""
                + TENANT + "\",\"data\":" + data + "}"));
    }

    @Test
    void aCustomersReceiptGoesToTheAssignedAgentOnly() {
        var publications = route("receipt.updated", "read", "customer", AGENT);

        assertThat(publications).hasSize(1);
        assertThat(publications.getFirst().channel()).isEqualTo("chat:tenant:" + TENANT + ":agent:" + AGENT);
        assertThat(publications.getFirst().data()).containsOnlyKeys("eventId", "type", "conversationId", "seq", "kind")
                .containsEntry("type", "receipt.updated").containsEntry("kind", "read")
                .containsEntry("seq", 4L).containsEntry("conversationId", CONVERSATION.toString());
    }

    @Test
    void anAgentsReceiptGoesToTheContactOnly() {
        var publications = route("receipt.updated", "delivered", "agent", AGENT);

        assertThat(publications).hasSize(1);
        assertThat(publications.getFirst().channel()).isEqualTo("chat:tenant:" + TENANT + ":contact:" + CONTACT);
        assertThat(publications.getFirst().data()).containsEntry("kind", "delivered");
    }

    @Test
    void aCustomersReceiptWithNoAgentIsToldToNobody() {
        assertThat(route("receipt.updated", "delivered", "customer", null)).isEmpty();
    }

    @Test
    void otherEventsAreRoutedAsBeforeAndCarryNoKind() {
        var publications = route("message.created", null, null, AGENT);

        assertThat(publications).extracting(Publication::channel)
                .containsExactly("chat:tenant:" + TENANT + ":agent:" + AGENT,
                        "chat:tenant:" + TENANT + ":contact:" + CONTACT);
        assertThat(publications).allSatisfy(publication -> assertThat(publication.data()).doesNotContainKey("kind"));
    }
}
