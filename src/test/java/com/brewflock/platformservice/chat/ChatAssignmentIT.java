package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Each command moves conversation, queue entry, assignment and counters together. */
class ChatAssignmentIT extends ChatAgentIT {

    @Test
    void anOfferIsAcceptedAnsweredAndClosed() {
        Person agent = agent(3);
        String session = visitor();
        String id = conversation(session);

        String offer = offered(id);

        assertConsistent();
        assertThat(reserved(agent)).isEqualTo(1);
        Reply offers = ok(staff("GET", ME + "/offers", agent, null));
        assertThat(offers.items()).singleElement().satisfies(item -> assertThat(item)
                .containsEntry("id", offer).containsEntry("status", "OFFERED").containsEntry("source", "AUTO")
                .containsEntry("conversationId", id).containsEntry("inboxId", inbox)
                .containsEntry("customerDisplayName", "Vera").containsEntry("agentUserId", agent.userId()));
        refused(staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "early")), 403, "CHAT_NOT_ASSIGNED");

        Reply accepted = ok(accept(agent, offer));

        assertThat(accepted.body()).containsEntry("status", "ACTIVE");
        assertThat(accepted.body().get("acceptedAt")).isNotNull();
        assertConsistent();
        assertThat(active(agent)).isEqualTo(1);
        assertThat(reserved(agent)).isZero();
        assertThat(widget("GET", "/conversations/" + id, session, null).string("handlingState"))
                .isEqualTo("HUMAN_ACTIVE");
        assertThat(ok(staff("GET", ME + "/conversations", agent, null)).items()).singleElement()
                .satisfies(item -> assertThat(item).containsEntry("id", id)
                        .containsEntry("assignedAgentUserId", agent.userId()));
        assertThat(staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "hi")).status()).isEqualTo(201);

        Reply closed = ok(close(agent, id));

        assertThat(closed.body()).containsEntry("lifecycle", "CLOSED").containsEntry("closeReason", "AGENT_CLOSED");
        assertConsistent();
        assertThat(active(agent)).isZero();
        assertThat(assignmentStatus(offer)).isEqualTo("RELEASED");
        assertThat(count("SELECT count(*) FROM platform.chat_participant WHERE conversation_id = ?::uuid "
                + "AND participant_type = 'AGENT' AND left_at IS NOT NULL", id)).isEqualTo(1);
        // 03.9: closed stays closed, and nothing reopens it
        refused(widget("POST", "/conversations/" + id + "/messages", session, message(UUID.randomUUID(), "x")),
                409, "CHAT_CONVERSATION_CLOSED");
        refused(staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "x")), 409, "CHAT_CONVERSATION_CLOSED");
        assertThat(staff("POST", chat(workspace, "/conversations/" + id + "/reopen"), owner, null).status())
                .isEqualTo(404);
        refused(accept(agent, offer), 409, "CHAT_ASSIGNMENT_STATE_CONFLICT");
        assertThat(ok(close(agent, id)).string("version")).isEqualTo(closed.string("version"));

        for (String type : List.of("assignment.offered", "assignment.accepted", "assignment.released",
                "conversation.closed")) {
            assertThat(events(type)).as(type).isEqualTo(1);
        }
        // The released agent is still named, so that they can be told
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND event_type IN ('assignment.released', 'conversation.closed') "
                + "AND payload->'data'->>'agentUserId' = ? AND payload->'data'->>'assignmentId' = ?",
                tenant, agent.userId(), offer)).isEqualTo(2);
    }

    @Test
    void aDeclinedOfferGoesBackToTheQueueAndToSomeoneElseFirst() {
        Person first = agent(3);
        String id = conversation(visitor());
        String offer = offered(id);
        Person second = agent(3);

        Reply declined = ok(decline(first, offer));

        assertThat(declined.body()).containsEntry("status", "DECLINED");
        assertConsistent();
        assertThat(reserved(first)).isZero();
        assertThat(events("assignment.declined")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.chat_queue_entry WHERE conversation_id = ?::uuid "
                + "AND status = 'WAITING' AND last_declined_user_id = ?::uuid AND attempt_count = 1 "
                + "AND next_attempt_at > now()", id, first.userId())).isEqualTo(1);
        // Backing off: nothing yet
        dispatcher.tick();
        assertThat(assignment(id)).isNull();

        admin.update("UPDATE platform.chat_queue_entry SET next_attempt_at = now() WHERE conversation_id = ?::uuid", id);
        admin.update("UPDATE platform.chat_pending_work SET due_at = now() WHERE kind = 'DISPATCH'");
        String next = offered(id);

        assertThat(one("SELECT agent_user_id::text FROM platform.chat_assignment WHERE id = ?::uuid", next))
                .isEqualTo(second.userId());
        refused(accept(first, offer), 409, "CHAT_ASSIGNMENT_STATE_CONFLICT");
        // Another agent's assignment does not exist
        refused(accept(first, next), 404, "CHAT_NOT_FOUND");
        refused(decline(first, next), 404, "CHAT_NOT_FOUND");
    }

    @Test
    void anOfferRunsOut() {
        Person agent = agent(3);
        String id = conversation(visitor());
        String offer = offered(id);
        admin.update("UPDATE platform.chat_assignment SET offer_expires_at = now() WHERE id = ?::uuid", offer);

        refused(accept(agent, offer), 409, "CHAT_OFFER_EXPIRED");
        refused(decline(agent, offer), 409, "CHAT_OFFER_EXPIRED");
        expiry.tick();

        assertThat(assignmentStatus(offer)).isEqualTo("EXPIRED");
        assertConsistent();
        assertThat(reserved(agent)).isZero();
        assertThat(events("assignment.expired")).isEqualTo(1);
        refused(accept(agent, offer), 409, "CHAT_OFFER_EXPIRED");
        assertThat(count("SELECT count(*) FROM platform.chat_pending_work WHERE tenant_id = ?::uuid "
                + "AND kind = 'OFFER_EXPIRY' AND due_at IS NOT NULL", tenant)).isZero();
    }

    @Test
    void anAgentWhoLetsTwoOffersRunOutIsAway() {
        Person agent = agent(3);
        String workforce = "SELECT workforce_status FROM platform.chat_agent WHERE tenant_id = ?::uuid "
                + "AND user_id = ?::uuid";

        for (String expected : List.of("AVAILABLE", "AWAY")) {
            String offer = offered(conversation(visitor()));
            admin.update("UPDATE platform.chat_assignment SET offer_expires_at = now() WHERE id = ?::uuid", offer);
            expiry.tick();
            assertThat(one(workforce, tenant, agent.userId())).isEqualTo(expected);
        }
        assertConsistent();
    }

    @Test
    void anAgentClaimsAWaitingEntry() {
        Person agent = agent(1);
        String id = conversation(visitor());
        String entry = entry(id);
        Reply queue = ok(staff("GET", chat(workspace, "/inboxes/" + inbox + "/queue"), agent, null));
        assertThat(queue.items()).singleElement().satisfies(item -> assertThat(item)
                .containsEntry("id", entry).containsEntry("conversationId", id).containsEntry("status", "WAITING")
                .containsEntry("customerDisplayName", "Vera"));
        status(agent, "AWAY");
        refused(claim(agent, entry), 409, "CHAT_AGENT_NOT_ELIGIBLE");
        status(agent, "AVAILABLE");

        Reply claimed = ok(claim(agent, entry));

        assertThat(claimed.body()).containsEntry("status", "ACTIVE").containsEntry("source", "MANUAL_PICK")
                .containsEntry("queueEntryId", entry);
        assertConsistent();
        assertThat(active(agent)).isEqualTo(1);
        assertThat(ok(claim(agent, entry)).string("id")).isEqualTo(claimed.string("id"));
        assertThat(active(agent)).isEqualTo(1);
        String other = conversation(visitor());
        refused(claim(agent, entry(other)), 409, "CHAT_CAPACITY_UNAVAILABLE");
        refused(claim(agent(1), entry), 409, "CHAT_QUEUE_ENTRY_NOT_WAITING");
        refused(claim(agent, UUID.randomUUID().toString()), 404, "CHAT_NOT_FOUND");
    }

    @Test
    void theCustomerClosingReleasesWhoeverHasIt() {
        Person agent = agent(3);
        String session = visitor();
        String offeredOne = conversation(session);
        offered(offeredOne);
        String activeOne = conversation(session);
        ok(accept(agent, offeredAfter(activeOne)));

        ok(widget("POST", "/conversations/" + offeredOne + "/close", session, null));
        ok(widget("POST", "/conversations/" + activeOne + "/close", session, null));

        assertConsistent();
        assertThat(active(agent)).isZero();
        assertThat(reserved(agent)).isZero();
        assertThat(events("assignment.released")).isEqualTo(2);
    }

    // The agent has one pending offer at a time, so the first one must be out of the way
    private String offeredAfter(String conversation) {
        admin.update("UPDATE platform.chat_agent SET max_pending_offers = 2 WHERE tenant_id = ?::uuid", tenant);
        return offered(conversation);
    }

    @Test
    void aSupervisorFreesTheConversationsOfAnAgentWhoIsGone() {
        Person gone = agent(3);
        Person colleague = agent(3);
        status(colleague, "OFFLINE");
        String other = inbox(workspace, "billing");
        String first = conversation(visitor());
        ok(accept(gone, offered(first)));
        String second = conversation(visitor());
        ok(accept(gone, offered(second)));
        status(gone, "OFFLINE");
        admin.update("UPDATE platform.chat_agent_session SET status = 'STALE' WHERE tenant_id = ?::uuid", tenant);

        refused(close(colleague, first), 403, "CHAT_NOT_ASSIGNED");
        refused(transfer(colleague, first, other), 403, "CHAT_NOT_ASSIGNED");
        Reply moved = ok(transfer(owner, first, other));
        Reply closed = ok(close(owner, second));

        assertThat(moved.body()).containsEntry("handlingState", "QUEUED").containsEntry("inboxId", other)
                .containsEntry("lifecycle", "OPEN");
        assertThat(moved.body().get("assignedAgentUserId")).isNull();
        assertThat(closed.body()).containsEntry("closeReason", "SUPERVISOR_CLOSED");
        assertConsistent();
        assertThat(active(gone)).isZero();
        assertThat(one("SELECT inbox_id::text FROM platform.chat_queue_entry WHERE conversation_id = ?::uuid "
                + "AND status = 'WAITING'", first)).isEqualTo(other);
    }

    @Test
    void theAssigneeTransfersOnce() {
        Person agent = agent(3);
        String other = inbox(workspace, "billing");
        String id = conversation(visitor());
        String offer = offered(id);
        refused(transfer(agent, id, other), 403, "CHAT_NOT_ASSIGNED");
        ok(accept(agent, offer));
        refused(transfer(agent, id, inbox), 422, "CHAT_INBOX_NOT_AVAILABLE");
        refused(transfer(agent, id, UUID.randomUUID().toString()), 422, "CHAT_INBOX_NOT_AVAILABLE");

        ok(transfer(agent, id, other));

        refused(transfer(agent, id, inbox), 403, "CHAT_NOT_ASSIGNED");
        assertConsistent();
        assertThat(active(agent)).isZero();
        assertThat(events("conversation.transferred")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND event_type = 'conversation.transferred' AND payload->'data'->>'fromInboxId' = ? "
                + "AND payload->'data'->>'inboxId' = ? AND payload->'data'->>'agentUserId' = ?",
                tenant, inbox, other, agent.userId())).isEqualTo(1);
        // A former assignee may still read it
        assertThat(staff("GET", chat(workspace, "/conversations/" + id + "/messages"), agent, null).status())
                .isEqualTo(200);
        ok(close(owner, id));
        refused(transfer(owner, id, inbox), 409, "CHAT_CONVERSATION_CLOSED");
    }

    @Test
    void theWorkspacesAgentsAreListedAndCommandsNeedEnrolment() {
        Person agent = agent(3);
        Reply mine = ok(staff("GET", ME, agent, null));
        assertThat(mine.body()).containsEntry("userId", agent.userId()).containsEntry("status", "AVAILABLE")
                .containsEntry("connected", true).containsEntry("inboxIds", List.of(inbox));
        assertThat(mine.string("maxConcurrent")).isEqualTo("3");
        assertThat(ok(staff("GET", chat(workspace, "/agents"), owner, null)).items())
                .extracting(item -> item.get("userId")).containsExactly(agent.userId());
        refused(staff("GET", chat(workspace, "/agents"), agent, null), 403, "CHAT_FORBIDDEN");

        Person member = member(workspace, "MEMBER");
        refused(staff("GET", ME, member, null), 404, "CHAT_NOT_FOUND");
        refused(staff("PUT", ME + "/sessions/" + UUID.randomUUID(), member, null), 404, "CHAT_NOT_FOUND");
        refused(staff("PUT", ME + "/status", member, "{\"status\":\"AVAILABLE\"}"), 404, "CHAT_NOT_FOUND");
        refused(staff("PUT", chat(workspace, "/inboxes/" + inbox + "/agents/" + member.userId()), owner,
                "{\"enabled\":true}"), 422, "CHAT_AGENT_INVALID");
        refused(staff("PUT", chat(workspace, "/agents/" + UUID.randomUUID()), owner, "{\"maxConcurrent\":1}"),
                422, "CHAT_AGENT_INVALID");
        refused(staff("PUT", chat(workspace, "/agents/" + member.userId()), agent, "{\"maxConcurrent\":1}"),
                403, "CHAT_FORBIDDEN");
        assertThat(staff("PUT", chat(workspace, "/agents/" + member.userId()), owner, "{\"maxConcurrent\":51}")
                .status()).isEqualTo(400);

        UUID tab = UUID.randomUUID();
        Reply lease = ok(staff("PUT", ME + "/sessions/" + tab, agent, null));
        assertThat(lease.body()).containsKeys("clientSessionId", "leaseExpiresAt");
        assertThat(staff("DELETE", ME + "/sessions/" + tab, agent, null).status()).isEqualTo(204);
        assertThat(staff("DELETE", ME + "/sessions/" + UUID.randomUUID(), agent, null).status()).isEqualTo(204);
        assertThat(count("SELECT count(*) FROM platform.chat_agent_session WHERE tenant_id = ?::uuid "
                + "AND client_session_id = ?::uuid AND status = 'DISCONNECTED'", tenant, tab.toString()))
                .isEqualTo(1);
    }

    @Test
    void anotherWorkspacesAgentIsRefused() {
        Person agent = agent(3);
        String id = conversation(visitor());
        String offer = offered(id);
        String elsewhere = workspace();
        add("workspaces/" + elsewhere, owner, "ADMIN");
        Person stranger = member(elsewhere, "ADMIN");

        refused(accept(stranger, offer), 403, "CHAT_FORBIDDEN");
        refused(claim(stranger, entry(id)), 403, "CHAT_FORBIDDEN");
        refused(close(stranger, id), 403, "CHAT_FORBIDDEN");
        refused(staff("POST", chat(elsewhere, "/assignments/" + offer + "/accept"), stranger, null),
                404, "CHAT_NOT_FOUND");
        refused(staff("POST", chat(elsewhere, "/queue-entries/" + entry(id) + "/claim"), stranger, null),
                404, "CHAT_NOT_FOUND");
        refused(staff("POST", chat(elsewhere, "/conversations/" + id + "/close"), stranger, null),
                404, "CHAT_NOT_FOUND");
        assertThat(assignmentStatus(offer)).isEqualTo("OFFERED");
        Map<String, Object> mine = ok(staff("GET", ME + "/offers", agent, null)).items().getFirst();
        assertThat(mine).containsEntry("workspaceId", workspace);
    }
}
