package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo.Publication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The delivered cursor, the other side's cursors, receipt events and typing (with a fake Centrifugo). */
class ChatReceiptsIT extends ChatIT {

    @MockitoBean
    Centrifugo centrifugo;

    @BeforeEach
    void realtimeIsOn() {
        when(centrifugo.configured()).thenReturn(true);
    }

    @Test
    void theDeliveredCursorOnlyMovesForwardAndNeverPastTheLastMessage() {
        String session = visitor();
        String id = conversation(session);
        widget("POST", "/conversations/" + id + "/messages", session, message(UUID.randomUUID(), "two"));
        String cursor = "/conversations/" + id + "/delivered-cursor";

        assertThat(widget("PUT", cursor, session, "{\"lastDeliveredSeq\":2}").string("lastDeliveredSeq"))
                .isEqualTo("2");
        assertThat(widget("PUT", cursor, session, "{\"lastDeliveredSeq\":1}").string("lastDeliveredSeq"))
                .isEqualTo("2");
        Reply ahead = widget("PUT", cursor, session, "{\"lastDeliveredSeq\":3}");
        assertThat(ahead.status()).isEqualTo(422);
        assertThat(ahead.string("code")).isEqualTo("CHAT_CURSOR_OUT_OF_RANGE");
        assertThat(widget("PUT", cursor, session, "{\"lastDeliveredSeq\":-1}").status()).isEqualTo(400);
        assertThat(widget("PUT", cursor, session, "{}").status()).isEqualTo(400);
        // The read cursor is untouched by a delivery: none stored yet, or still 0
        assertThat(String.valueOf(widget("GET", "/conversations/" + id, session, null).body().get("myLastReadSeq")))
                .isIn("null", "0");
    }

    @Test
    void theDeliveredCursorHasTheSameGuardsAsTheReadCursor() {
        String session = visitor();
        String id = conversation(session);
        String body = "{\"lastDeliveredSeq\":1}";
        Person agent = member(workspace, "MEMBER");
        Person stranger = member(workspace, "MEMBER");
        assign(id, agent);
        String path = chat(workspace, "/conversations/" + id + "/delivered-cursor");

        assertThat(send("PUT", WIDGET + "/conversations/" + id + "/delivered-cursor", body, "Origin", SHOP,
                "X-Chat-Session", null).status()).isEqualTo(401);
        assertThat(send("PUT", WIDGET + "/conversations/" + id + "/delivered-cursor", body, "Origin",
                "https://evil.example.com", "X-Chat-Session", session).string("code"))
                .isEqualTo("CHAT_ORIGIN_NOT_ALLOWED");
        assertThat(widget("PUT", "/conversations/" + UUID.randomUUID() + "/delivered-cursor", session, body)
                .string("code")).isEqualTo("CHAT_NOT_FOUND");
        assertThat(staff("PUT", path, agent, body).status()).isEqualTo(200);
        // Not in the conversation: it does not exist for them
        assertThat(staff("PUT", path, stranger, body).string("code")).isEqualTo("CHAT_NOT_FOUND");
        assertThat(staff("PUT", path, agent, "{\"lastDeliveredSeq\":2}").string("code"))
                .isEqualTo("CHAT_CURSOR_OUT_OF_RANGE");
    }

    @Test
    void eachSideSeesTheOthersCursorsAndAReadCountsAsDelivered() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        assign(id, agent);
        String path = chat(workspace, "/conversations/" + id);
        assertThat(staff("POST", path + "/messages", agent, message(UUID.randomUUID(), "Hi")).status())
                .isEqualTo(201);
        assertThat(peers(widget("GET", "/conversations/" + id, session, null))).containsExactly("0", "0");
        assertThat(peers(staff("GET", path, agent, null))).containsExactly("0", "0");

        widget("PUT", "/conversations/" + id + "/read-cursor", session, "{\"lastReadSeq\":2}");
        assertThat(peers(staff("GET", path, agent, null))).containsExactly("2", "2");
        assertThat(peers(widget("GET", "/conversations/" + id, session, null))).containsExactly("0", "0");

        assertThat(staff("PUT", path + "/delivered-cursor", agent, "{\"lastDeliveredSeq\":2}").status())
                .isEqualTo(200);
        assertThat(peers(widget("GET", "/conversations/" + id, session, null))).containsExactly("0", "2");
        assertThat(staff("PUT", path + "/read-cursor", agent, "{\"lastReadSeq\":1}").status()).isEqualTo(200);
        assertThat(peers(widget("GET", "/conversations/" + id, session, null))).containsExactly("1", "2");
        assertThat(peers(widget("GET", "/conversations", session, null).items().getFirst())).containsExactly("1", "2");
        assertThat(peers(staff("GET", "/api/v1/chat/agents/me/conversations", agent, null).items().getFirst()))
                .containsExactly("2", "2");
        assertThat(peers(staff("POST", path + "/close", agent, null))).containsExactly("2", "2");
    }

    @Test
    void aCursorThatMovesForwardIsAnnouncedToTheOtherSideOnlyOnce() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        assign(id, agent);
        String path = chat(workspace, "/conversations/" + id);

        widget("PUT", "/conversations/" + id + "/read-cursor", session, "{\"lastReadSeq\":1}");
        widget("PUT", "/conversations/" + id + "/read-cursor", session, "{\"lastReadSeq\":1}");
        widget("PUT", "/conversations/" + id + "/read-cursor", session, "{\"lastReadSeq\":0}");
        assertThat(receipts()).containsExactly("read|customer|1|" + agent.userId());

        staff("PUT", path + "/delivered-cursor", agent, "{\"lastDeliveredSeq\":1}");
        staff("PUT", path + "/delivered-cursor", agent, "{\"lastDeliveredSeq\":1}");
        staff("PUT", path + "/read-cursor", agent, "{\"lastReadSeq\":1}");
        staff("PUT", path + "/read-cursor", agent, "{\"lastReadSeq\":1}");
        assertThat(receipts()).hasSize(3).contains("delivered|agent|1|" + agent.userId(),
                "read|agent|1|" + agent.userId());
        // The read already counted as delivered: a later delivery of the same message says nothing
        widget("PUT", "/conversations/" + id + "/delivered-cursor", session, "{\"lastDeliveredSeq\":1}");
        assertThat(receipts()).hasSize(3);
    }

    @Test
    void theAssignedAgentsTypingGoesToTheCustomersChannelOnly() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        assign(id, agent);
        String typing = chat(workspace, "/conversations/" + id + "/typing");
        long outbox = count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid", tenant);

        assertThat(staff("POST", typing, agent, "{\"typing\":true}").status()).isEqualTo(204);

        var published = ArgumentCaptor.forClass(List.class);
        verify(centrifugo).publish(anyString(), published.capture());
        var publication = (Publication) published.getValue().getFirst();
        assertThat(publication.channel()).isEqualTo("chat:tenant:" + tenant + ":contact:" + contact(id));
        assertThat(publication.data()).containsEntry("type", "typing").containsEntry("typing", true)
                .containsEntry("conversationId", id).containsOnlyKeys("eventId", "type", "conversationId", "typing");
        assertThat(UUID.fromString((String) publication.data().get("eventId"))).isNotNull();
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid", tenant))
                .isEqualTo(outbox);
    }

    @Test
    void theCustomersTypingGoesToTheAssignedAgentsChannel() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        String typing = "/conversations/" + id + "/typing";

        // Nobody has it yet
        assertThat(widget("POST", typing, session, "{\"typing\":true}").status()).isEqualTo(204);
        verify(centrifugo, never()).publish(anyString(), anyList());

        assign(id, agent);
        assertThat(widget("POST", typing, session, "{\"typing\":false}").status()).isEqualTo(204);

        var published = ArgumentCaptor.forClass(List.class);
        verify(centrifugo).publish(anyString(), published.capture());
        var publication = (Publication) published.getValue().getFirst();
        assertThat(publication.channel()).isEqualTo("chat:tenant:" + tenant + ":agent:" + agent.userId());
        assertThat(publication.data()).containsEntry("typing", false).containsEntry("type", "typing");
    }

    @Test
    void typingIsRefusedLikeSendingAndIgnoredWhenClosed() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        Person other = member(workspace, "MEMBER");
        assign(id, agent);
        String staffTyping = chat(workspace, "/conversations/" + id + "/typing");
        String customerTyping = "/conversations/" + id + "/typing";

        assertThat(staff("POST", staffTyping, other, "{\"typing\":true}").string("code"))
                .isEqualTo("CHAT_NOT_ASSIGNED");
        assertThat(staff("POST", staffTyping, owner, "{\"typing\":true}").string("code"))
                .isEqualTo("CHAT_NOT_ASSIGNED");
        assertThat(staff("POST", staffTyping, agent, "{}").status()).isEqualTo(400);
        assertThat(staff("POST", staffTyping, agent, "{\"typing\":\"yes\"}").status()).isEqualTo(400);
        assertThat(widget("POST", "/conversations/" + UUID.randomUUID() + "/typing", session, "{\"typing\":true}")
                .string("code")).isEqualTo("CHAT_NOT_FOUND");
        assertThat(widget("POST", customerTyping, visitor(), "{\"typing\":true}").string("code"))
                .isEqualTo("CHAT_NOT_FOUND");
        assertThat(send("POST", WIDGET + customerTyping, "{\"typing\":true}", "Origin", "https://evil.example.com",
                "X-Chat-Session", session).string("code")).isEqualTo("CHAT_ORIGIN_NOT_ALLOWED");
        verify(centrifugo, never()).publish(anyString(), anyList());

        assertThat(widget("POST", "/conversations/" + id + "/close", session, null).status()).isEqualTo(200);
        assertThat(widget("POST", customerTyping, session, "{\"typing\":true}").status()).isEqualTo(204);
        assertThat(staff("POST", staffTyping, agent, "{\"typing\":true}").status()).isEqualTo(204);
        verify(centrifugo, never()).publish(anyString(), anyList());
    }

    @Test
    void aFailingCentrifugoNeverMakesTypingFail() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        assign(id, agent);
        doThrow(new IllegalStateException("down")).when(centrifugo).publish(anyString(), any());

        assertThat(staff("POST", chat(workspace, "/conversations/" + id + "/typing"), agent, "{\"typing\":true}")
                .status()).isEqualTo(204);
        assertThat(widget("POST", "/conversations/" + id + "/typing", session, "{\"typing\":true}").status())
                .isEqualTo(204);
        verify(centrifugo, org.mockito.Mockito.times(2)).publish(anyString(), anyList());
    }

    // ---- helpers ----

    private String contact(String conversation) {
        return admin.queryForObject("SELECT contact_id::text FROM platform.chat_conversation WHERE id = ?::uuid",
                String.class, conversation);
    }

    /** peerLastReadSeq and peerLastDeliveredSeq as text. */
    private static List<String> peers(Reply reply) {
        return peers(reply.body());
    }

    private static List<String> peers(java.util.Map<String, Object> conversation) {
        return List.of(String.valueOf(conversation.get("peerLastReadSeq")),
                String.valueOf(conversation.get("peerLastDeliveredSeq")));
    }

    /** kind|by|seq|agentUserId of every receipt event of the tenant, oldest first (the order is not asserted across statements). */
    private List<String> receipts() {
        return admin.queryForList("SELECT (payload->'data'->>'kind') || '|' || (payload->'data'->>'by') || '|' || "
                + "(payload->'data'->>'seq') || '|' || coalesce(payload->'data'->>'agentUserId', '') "
                + "FROM platform.chat_outbox WHERE tenant_id = ?::uuid AND event_type = 'receipt.updated' "
                + "ORDER BY created_at", String.class, tenant);
    }
}
