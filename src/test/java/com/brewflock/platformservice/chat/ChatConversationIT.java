package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.UnleashServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Opening and closing conversations, and the two switches that turn chat off. */
class ChatConversationIT extends ChatIT {

    private static final String FLAG = "capability.human-chat";

    private final UnleashServer unleash = UnleashServer.start();

    @DynamicPropertySource
    static void flags(DynamicPropertyRegistry registry) throws IOException {
        UnleashServer server = UnleashServer.start();
        var backup = Files.createTempFile("flags", ".json");
        Files.delete(backup);
        registry.add("app.flags.unleash-url", server::url);
        registry.add("app.flags.unleash-token", () -> UnleashServer.CLIENT_TOKEN);
        registry.add("app.flags.refresh-seconds", () -> "1");
        registry.add("app.flags.backup-file", backup::toString);
    }

    @BeforeAll
    static void theSwitchStartsOn() {
        UnleashServer.start().set(FLAG, true);
    }

    @BeforeEach
    void chatIsRolledOut() {
        unleash.set(FLAG, true);
        await(() -> bootstrap(widgetKey, null, null).status() == 201);
    }

    @Test
    void aConversationIsCreatedWholeAndQueued() {
        String session = visitor();

        Reply created = widget("POST", "/conversations", session, "{\"clientMessageId\":\"" + UUID.randomUUID()
                + "\",\"body\":\"my order number is 4711-secret\",\"subject\":\"Order\",\"ignored\":1}");

        assertThat(created.status()).as(created.text()).isEqualTo(201);
        assertThat(created.body()).containsEntry("lifecycle", "OPEN").containsEntry("handlingState", "QUEUED")
                .containsEntry("subject", "Order").containsEntry("inboxId", inbox)
                .containsEntry("workspaceId", workspace);
        assertThat(created.string("lastMessageSeq")).isEqualTo("1");
        assertThat(rows("chat_conversation")).isEqualTo(1);
        assertThat(rows("chat_participant")).isEqualTo(1);
        assertThat(rows("chat_message")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.chat_queue_entry WHERE tenant_id = ?::uuid "
                + "AND status = 'WAITING' AND inbox_id = ?::uuid", tenant, inbox)).isEqualTo(1);
        assertThat(admin.queryForList("SELECT event_type FROM platform.chat_outbox WHERE tenant_id = ?::uuid",
                String.class, tenant))
                .containsExactlyInAnyOrder("conversation.created", "queue.entry.created", "message.created");
        assertThat(admin.queryForList("SELECT kind FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND due_at <= now()", String.class, tenant)).containsExactlyInAnyOrder("DISPATCH", "OUTBOX");
        // The envelope of the contract, ids only
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND payload->>'eventId' = event_id::text AND payload->>'eventType' = event_type "
                + "AND payload->>'tenantId' = tenant_id::text AND payload->'aggregate'->>'id' = ? "
                + "AND payload->'data'->>'conversationId' = ? AND payload->>'occurredAt' LIKE '%Z'",
                tenant, created.string("id"), created.string("id"))).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE payload::text LIKE '%4711-secret%'"))
                .isZero();
    }

    @Test
    void nothingIsLeftWhenAPartFails() {
        String session = visitor();
        admin.execute("REVOKE INSERT ON platform.chat_outbox FROM platform_app_rw");
        try {
            assertThat(widget("POST", "/conversations", session, message(UUID.randomUUID(), "x")).status())
                    .isEqualTo(500);
        } finally {
            admin.execute("GRANT INSERT ON platform.chat_outbox TO platform_app_rw");
        }
        for (String table : new String[] {"chat_conversation", "chat_participant", "chat_message",
                "chat_queue_entry", "chat_pending_work"}) {
            assertThat(rows(table)).as(table).isZero();
        }
    }

    @Test
    void theSameCreateInParallelMakesOneConversation() {
        String session = visitor();
        UUID id = UUID.randomUUID();

        var replies = together(10, i -> widget("POST", "/conversations", session, message(id, "Hello")));

        assertThat(replies).extracting(Reply::status).containsOnly(200, 201).filteredOn(s -> s == 201).hasSize(1);
        assertThat(replies).extracting(reply -> reply.string("id")).containsOnly(replies.getFirst().string("id"));
        assertThat(rows("chat_conversation")).isEqualTo(1);
        assertThat(rows("chat_outbox")).isEqualTo(3);
        Reply changed = widget("POST", "/conversations", session, message(id, "Goodbye"));
        assertThat(changed.status()).isEqualTo(409);
        assertThat(changed.string("code")).isEqualTo("CHAT_IDEMPOTENCY_CONFLICT");
        // Another visitor may use the same id for their own
        assertThat(widget("POST", "/conversations", visitor(), message(id, "Hello")).status()).isEqualTo(201);
    }

    @Test
    void aContactHasAtMostFiveOpenConversations() {
        String session = visitor();

        var replies = together(8, i -> widget("POST", "/conversations", session,
                message(UUID.randomUUID(), "Hello")));

        assertThat(replies).extracting(Reply::status).filteredOn(s -> s == 201).hasSize(5);
        assertThat(replies).filteredOn(reply -> reply.status() != 201).allSatisfy(reply -> {
            assertThat(reply.status()).isEqualTo(409);
            assertThat(reply.string("code")).isEqualTo("CHAT_TOO_MANY_OPEN_CONVERSATIONS");
        });
        String one = replies.stream().filter(reply -> reply.status() == 201).findFirst().orElseThrow().string("id");
        assertThat(widget("POST", "/conversations/" + one + "/close", session, null).status()).isEqualTo(200);
        assertThat(widget("POST", "/conversations", session, message(UUID.randomUUID(), "again")).status())
                .isEqualTo(201);
    }

    @Test
    void closingEndsTheQueueEntryOnceAndStopsNewMessages() {
        String session = visitor();
        UUID first = UUID.randomUUID();
        String id = widget("POST", "/conversations", session, message(first, "Hello")).string("id");
        String path = "/conversations/" + id;

        var replies = together(5, i -> widget("POST", path + "/close", session, null));

        assertThat(replies).allSatisfy(reply -> {
            assertThat(reply.status()).as(reply.text()).isEqualTo(200);
            assertThat(reply.body()).containsEntry("lifecycle", "CLOSED").containsEntry("handlingState", "UNASSIGNED")
                    .containsEntry("closeReason", "CUSTOMER_CLOSED");
            assertThat(reply.string("version")).isEqualTo("1");
            assertThat(reply.body().get("closedAt")).isNotNull();
        });
        assertThat(count("SELECT count(*) FROM platform.chat_queue_entry WHERE tenant_id = ?::uuid "
                + "AND status = 'CANCELLED'", tenant)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND event_type = 'conversation.closed'", tenant)).isEqualTo(1);
        Reply late = widget("POST", path + "/messages", session, message(UUID.randomUUID(), "wait"));
        assertThat(late.status()).isEqualTo(409);
        assertThat(late.string("code")).isEqualTo("CHAT_CONVERSATION_CLOSED");
        // A retry of an earlier send is answered, closed or not; the history stays
        assertThat(widget("POST", "/conversations", session, message(first, "Hello")).status()).isEqualTo(200);
        assertThat(widget("GET", path + "/messages", session, null).items()).hasSize(1);
    }

    @Test
    void theRolloutSwitchRefusesCustomersAndStaff() {
        String session = visitor();
        unleash.set(FLAG, false);
        try {
            await(() -> widget("GET", "/conversations", session, null).status() == 403);
            assertNotEnabled(widget("GET", "/conversations", session, null));
            assertNotEnabled(bootstrap(widgetKey, null, null));
            assertNotEnabled(staff("GET", chat(workspace, "/inboxes"), owner, null));
            assertNotEnabled(staff("GET", chat(workspace, "/conversations"), owner, null));
        } finally {
            // The next test's setup calls chat before its own @BeforeEach: leave the switch as found
            unleash.set(FLAG, true);
            await(() -> widget("GET", "/conversations", session, null).status() == 200);
        }
    }

    @Test
    void withoutTheEntitlementCustomersAndStaffAreRefused() {
        String session = visitor();
        admin.update("INSERT INTO platform.tenant_capability_override "
                + "(tenant_id, capability_id, enabled, reason) SELECT ?::uuid, id, false, 'test' FROM platform.capability WHERE code = 'HUMAN_CHAT'", tenant);

        assertNotEnabled(widget("GET", "/conversations", session, null));
        assertNotEnabled(bootstrap(widgetKey, null, null));
        assertNotEnabled(staff("GET", chat(workspace, "/inboxes"), owner, null));
        assertThat(staff("POST", chat(workspace, "/inboxes"), owner, "{\"code\":\"xx\",\"name\":\"x\"}")
                .status()).isEqualTo(403);
    }

    @Test
    void withoutRealtimeSettingsTheTokenIsUnavailableAfterTheAccessChecks() {
        String session = visitor();

        Reply unavailable = widget("POST", "/realtime/token", session, null);
        assertThat(unavailable.status()).as(unavailable.text()).isEqualTo(503);
        assertThat(unavailable.string("code")).isEqualTo("CHAT_REALTIME_UNAVAILABLE");
        assertThat(widget("POST", "/realtime/token", "nonsense", null).status()).isEqualTo(401);
    }

    private static void assertNotEnabled(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(403);
        assertThat(reply.string("code")).isEqualTo("CHAT_NOT_ENABLED");
    }

    private long rows(String table) {
        return count("SELECT count(*) FROM platform." + table + " WHERE tenant_id = ?::uuid", tenant);
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition within 30 s").isLessThan(deadline);
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
