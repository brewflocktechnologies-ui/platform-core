package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.chat.internal.assignment.Dispatcher;
import com.brewflock.platformservice.chat.internal.assignment.OfferExpiry;
import com.brewflock.platformservice.chat.internal.assignment.PresenceSweeper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Agents and their work: what the assignment tests share. The workers are off; a test ticks them itself. */
abstract class ChatAgentIT extends ChatIT {

    static final String ME = "/api/v1/chat/agents/me";

    @Autowired
    Dispatcher dispatcher;
    @Autowired
    OfferExpiry expiry;
    @Autowired
    PresenceSweeper sweeper;

    @BeforeEach
    void otherTestsWorkIsNotDue() {
        admin.update("UPDATE platform.chat_pending_work SET due_at = NULL");
    }

    /** Enrolled, in the inbox, connected and AVAILABLE. */
    Person agent(int capacity) {
        Person person = member(workspace, "MEMBER");
        enrol(person, capacity);
        join(person, inbox, true);
        heartbeat(person, UUID.randomUUID());
        status(person, "AVAILABLE");
        return person;
    }

    void enrol(Person person, int capacity) {
        ok(staff("PUT", chat(workspace, "/agents/" + person.userId()), owner,
                "{\"maxConcurrent\":" + capacity + "}"));
    }

    void join(Person person, String inInbox, boolean enabled) {
        ok(staff("PUT", chat(workspace, "/inboxes/" + inInbox + "/agents/" + person.userId()), owner,
                "{\"enabled\":" + enabled + "}"));
    }

    void heartbeat(Person person, UUID clientSession) {
        ok(staff("PUT", ME + "/sessions/" + clientSession, person, null));
    }

    void status(Person person, String status) {
        ok(staff("PUT", ME + "/status", person, "{\"status\":\"" + status + "\"}"));
    }

    static Reply ok(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply;
    }

    static void refused(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.string("code")).isEqualTo(code);
    }

    // ---- work ----

    Reply accept(Person agent, String assignment) {
        return staff("POST", chat(workspace, "/assignments/" + assignment + "/accept"), agent, null);
    }

    Reply decline(Person agent, String assignment) {
        return staff("POST", chat(workspace, "/assignments/" + assignment + "/decline"), agent, null);
    }

    Reply claim(Person agent, String entry) {
        return staff("POST", chat(workspace, "/queue-entries/" + entry + "/claim"), agent, null);
    }

    Reply close(Person as, String conversation) {
        return staff("POST", chat(workspace, "/conversations/" + conversation + "/close"), as, null);
    }

    Reply transfer(Person as, String conversation, String toInbox) {
        return staff("POST", chat(workspace, "/conversations/" + conversation + "/transfer"), as,
                "{\"toInboxId\":\"" + toInbox + "\"}");
    }

    /** The current queue entry of a conversation, or null. */
    String entry(String conversation) {
        return one("SELECT id::text FROM platform.chat_queue_entry WHERE conversation_id = ?::uuid "
                + "AND status IN ('WAITING', 'OFFERED')", conversation);
    }

    /** The current assignment of a conversation, or null. */
    String assignment(String conversation) {
        return one("SELECT id::text FROM platform.chat_assignment WHERE conversation_id = ?::uuid "
                + "AND status IN ('OFFERED', 'ACTIVE')", conversation);
    }

    String one(String sql, Object... args) {
        var found = admin.queryForList(sql, String.class, args);
        return found.isEmpty() ? null : found.getFirst();
    }

    String assignmentStatus(String assignment) {
        return one("SELECT status FROM platform.chat_assignment WHERE id = ?::uuid", assignment);
    }

    /** Dispatches and returns the offer made for the conversation. */
    String offered(String conversation) {
        dispatcher.tick();
        String id = assignment(conversation);
        assertThat(id).as("an offer").isNotNull();
        return id;
    }

    long active(Person agent) {
        return counter("active_count", agent);
    }

    long reserved(Person agent) {
        return counter("reserved_count", agent);
    }

    private long counter(String column, Person agent) {
        return count("SELECT " + column + " FROM platform.chat_agent WHERE tenant_id = ?::uuid AND user_id = ?::uuid",
                tenant, agent.userId());
    }

    long events(String type) {
        return count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid AND event_type = ?",
                tenant, type);
    }

    /** Conversation, queue entry, assignment and counters say the same thing. */
    void assertConsistent() {
        assertThat(admin.queryForList("""
                SELECT c.handling_state || ' entry=' || e.s || ' assignment=' || a.s
                FROM platform.chat_conversation c
                CROSS JOIN LATERAL (SELECT coalesce(string_agg(status, ','), '-') s FROM platform.chat_queue_entry
                    WHERE conversation_id = c.id AND status IN ('WAITING', 'OFFERED')) e
                CROSS JOIN LATERAL (SELECT coalesce(string_agg(status, ','), '-') s FROM platform.chat_assignment
                    WHERE conversation_id = c.id AND status IN ('OFFERED', 'ACTIVE')) a
                WHERE c.tenant_id = ?::uuid AND (c.handling_state, e.s, a.s) NOT IN (('QUEUED', 'WAITING', '-'),
                    ('OFFERED', 'OFFERED', 'OFFERED'), ('HUMAN_ACTIVE', '-', 'ACTIVE'), ('UNASSIGNED', '-', '-'))
                """, String.class, tenant)).isEmpty();
        assertThat(admin.queryForList("""
                SELECT g.user_id || ' active=' || g.active_count || ' reserved=' || g.reserved_count
                FROM platform.chat_agent g WHERE g.tenant_id = ?::uuid AND (
                    g.active_count <> (SELECT count(*) FROM platform.chat_assignment a WHERE a.tenant_id = g.tenant_id
                        AND a.agent_user_id = g.user_id AND a.status = 'ACTIVE')
                    OR g.reserved_count <> (SELECT count(*) FROM platform.chat_assignment a
                        WHERE a.tenant_id = g.tenant_id AND a.agent_user_id = g.user_id AND a.status = 'OFFERED'))
                """, String.class, tenant)).isEmpty();
    }
}
