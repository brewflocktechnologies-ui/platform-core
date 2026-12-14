package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A visitor, a workspace and a tenant each see their own conversations and nothing else. */
class ChatIsolationIT extends ChatIT {

    @Test
    void aVisitorCannotReachAnotherVisitorsConversation() {
        String mine = visitor();
        String theirs = visitor();
        String id = conversation(theirs);
        conversation(mine);

        assertNotFound(widget("GET", "/conversations/" + id, mine, null));
        assertNotFound(widget("GET", "/conversations/" + id + "/messages", mine, null));
        assertNotFound(widget("POST", "/conversations/" + id + "/messages", mine,
                message(UUID.randomUUID(), "let me in")));
        assertNotFound(widget("PUT", "/conversations/" + id + "/read-cursor", mine, "{\"lastReadSeq\":1}"));
        assertNotFound(widget("POST", "/conversations/" + id + "/close", mine, null));
        assertThat(widget("GET", "/conversations", mine, null).items()).hasSize(1)
                .noneSatisfy(item -> assertThat(item.get("id")).isEqualTo(id));
        assertThat(widget("GET", "/conversations/" + id, theirs, null).string("lifecycle")).isEqualTo("OPEN");
        assertThat(widget("GET", "/conversations/" + id, theirs, null).body())
                .doesNotContainKeys("customer", "assignedAgentUserId");
    }

    @Test
    void anotherTenantSeesNothing() {
        String id = conversation(visitor());
        String firstTenant = tenant;
        String firstWorkspace = workspace;
        aWorkspaceWithAWidget();
        String stranger = visitor();

        assertNotFound(widget("GET", "/conversations/" + id, stranger, null));
        assertNotFound(staff("GET", chat(workspace, "/conversations/" + id), owner, null));
        assertNotFound(staff("GET", chat(workspace, "/conversations/" + id + "/messages"), owner, null));
        // The other tenant's workspace does not exist in this one, and this owner is no member of that tenant
        assertNotFound(staff("GET", chat(firstWorkspace, "/conversations"), owner, null));
        tenant = firstTenant;
        assertThat(staff("GET", chat(firstWorkspace, "/conversations"), owner, null).status()).isEqualTo(403);
    }

    @Test
    void staffReachOnlyTheirWorkspaceAndOnlyWithTheRole() {
        String id = conversation(visitor());
        String second = workspace();
        Person elsewhere = member(second, "ADMIN");
        Person agent = member(workspace, "MEMBER");

        // Supervisor of another workspace
        assertNotFound(staff("GET", chat(second, "/conversations/" + id), elsewhere, null));
        assertNotFound(staff("GET", chat(second, "/conversations/" + id + "/messages"), elsewhere, null));
        assertThat(staff("GET", chat(second, "/conversations"), elsewhere, null).items()).isEmpty();
        assertForbidden(staff("GET", chat(workspace, "/conversations"), elsewhere, null));
        assertForbidden(staff("GET", chat(workspace, "/conversations/" + id), elsewhere, null));
        // The tenant's owner does not read chats of a workspace they are not in
        assertForbidden(staff("GET", chat(second, "/conversations"), owner, null));
        // An agent sees a conversation's summary, not its messages, and lists nothing
        assertThat(staff("GET", chat(workspace, "/conversations/" + id), agent, null).status()).isEqualTo(200);
        assertForbidden(staff("GET", chat(workspace, "/conversations"), agent, null));
        assertNotFound(staff("GET", chat(workspace, "/conversations/" + id + "/messages"), agent, null));
        assertNotFound(staff("PUT", chat(workspace, "/conversations/" + id + "/read-cursor"), agent,
                "{\"lastReadSeq\":1}"));
        Reply send = staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "hi"));
        assertThat(send.status()).isEqualTo(403);
        assertThat(send.string("code")).isEqualTo("CHAT_NOT_ASSIGNED");
    }

    @Test
    void aSupervisorReadsAndListsButDoesNotReply() {
        String session = visitor();
        String first = conversation(session);
        String second = conversation(session);
        String sales = inbox(workspace, "sales");
        String list = chat(workspace, "/conversations");

        Reply all = staff("GET", list, owner, null);
        assertThat(all.items()).extracting(item -> item.get("id")).containsExactly(second, first);
        assertThat(all.items().getFirst()).containsKeys("customer", "assignedAgentUserId");
        assertThat(all.text()).contains("\"displayName\":\"Vera\"");
        assertThat(staff("GET", list + "?limit=1&beforeId=" + second, owner, null).items())
                .extracting(item -> item.get("id")).containsExactly(first);
        assertThat(staff("GET", list + "?lifecycle=CLOSED", owner, null).items()).isEmpty();
        assertThat(staff("GET", list + "?inboxId=" + sales, owner, null).items()).isEmpty();
        assertThat(staff("GET", list + "?inboxId=" + inbox + "&lifecycle=OPEN", owner, null).items()).hasSize(2);
        assertThat(staff("GET", list + "?lifecycle=open", owner, null).status()).isEqualTo(400);
        assertThat(staff("GET", list + "/" + first + "/messages", owner, null).items()).hasSize(1);
        assertThat(staff("POST", list + "/" + first + "/messages", owner, message(UUID.randomUUID(), "hi"))
                .string("code")).isEqualTo("CHAT_NOT_ASSIGNED");
    }

    @Test
    void theAssigneeRepliesUntilTheAssignmentEnds() {
        String session = visitor();
        String id = conversation(session);
        Person agent = member(workspace, "MEMBER");
        assign(id, agent);
        String path = chat(workspace, "/conversations/" + id);
        UUID messageId = UUID.randomUUID();

        Reply sent = staff("POST", path + "/messages", agent, message(messageId, "How can I help?"));
        assertThat(sent.status()).as(sent.text()).isEqualTo(201);
        assertThat(sent.string("senderType")).isEqualTo("AGENT");
        assertThat(sent.string("seq")).isEqualTo("2");
        assertThat(staff("GET", path, agent, null).string("assignedAgentUserId")).isEqualTo(agent.userId());
        assertThat(staff("PUT", path + "/read-cursor", agent, "{\"lastReadSeq\":2}").status()).isEqualTo(200);
        assertThat(staff("GET", path, agent, null).string("myLastReadSeq")).isEqualTo("2");
        // The customer's cursor is their own
        assertThat(widget("GET", "/conversations/" + id, session, null).body().get("myLastReadSeq")).isNull();
        assertThat(admin.queryForObject("SELECT payload->'data'->>'agentUserId' FROM platform.chat_outbox "
                        + "WHERE tenant_id = ?::uuid AND payload->'data'->>'messageId' = ?", String.class, tenant,
                sent.string("id"))).isEqualTo(agent.userId());

        admin.update("UPDATE platform.chat_assignment SET status = 'RELEASED' WHERE tenant_id = ?::uuid", tenant);

        assertThat(staff("POST", path + "/messages", agent, message(UUID.randomUUID(), "one more")).string("code"))
                .isEqualTo("CHAT_NOT_ASSIGNED");
        // The retry of what was already sent still answers, and a former assignee keeps the history
        assertThat(staff("POST", path + "/messages", agent, message(messageId, "How can I help?")).status())
                .isEqualTo(200);
        assertThat(staff("GET", path + "/messages", agent, null).items()).hasSize(2);

        admin.update("UPDATE platform.workspace_membership SET status = 'REVOKED' "
                + "WHERE tenant_id = ?::uuid AND user_id = ?::uuid", tenant, agent.userId());
        for (String suffix : List.of("", "/messages")) {
            assertForbidden(staff("GET", path + suffix, agent, null));
        }
    }

    private static void assertNotFound(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(404);
        assertThat(reply.string("code")).isEqualTo("CHAT_NOT_FOUND");
    }

    private static void assertForbidden(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(403);
        assertThat(reply.string("code")).isEqualTo("CHAT_FORBIDDEN");
    }
}
