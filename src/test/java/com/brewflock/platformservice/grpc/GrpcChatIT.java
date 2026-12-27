package com.brewflock.platformservice.grpc;

import com.brewflock.contracts.chat.v1.*;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.TestIssuer;
import com.brewflock.platformservice.chat.internal.assignment.Dispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** platform.chat.v1 held against the REST chat API. Workers are off; the dispatcher is ticked here. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GrpcChatIT extends GrpcParity {

    private static final String SHOP = "https://shop.example.com";
    private static final String ME = "/api/v1/chat/agents/me";

    @Autowired
    Dispatcher dispatcher;

    private String workspace;
    private String inbox;
    private String widgetKey;
    private String organization;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
        // Tokens are only signed here: no Centrifugo is called
        registry.add("app.chat.centrifugo.api-url", () -> "http://127.0.0.1:1/api");
        registry.add("app.chat.centrifugo.api-key", () -> "it-key");
        registry.add("app.chat.centrifugo.token-secret", () -> "it-token-secret-of-32-bytes-or-more");
        registry.add("app.chat.centrifugo.public-url", () -> "ws://realtime.test/connection/websocket");
    }

    @BeforeEach
    void aWorkspaceWithAWidget() {
        admin.update("UPDATE platform.chat_pending_work SET due_at = NULL");
        organization = created("/api/v1/organizations", "{\"name\":\"Org\"}");
        add("organizations/" + organization, owner, "ADMIN");
        workspace = created("/api/v1/organizations/" + organization + "/workspaces", "{\"name\":\"Desk\"}");
        add("workspaces/" + workspace, owner, "ADMIN");
        inbox = created(chat("/inboxes"), "{\"code\":\"main\",\"name\":\"Inbox\"}");
        var site = staff("POST", "/widget-sites", "{\"inboxId\":\"" + inbox + "\",\"name\":\"Shop\","
                + "\"allowedOrigins\":[\"" + SHOP + "\"],\"allowAnonymous\":true}");
        widgetKey = (String) site.body().get("publicKey");
    }

    @Test
    void setupAnswersWhatRestAnswers() {
        var create = CreateInboxRequest.newBuilder().setWorkspaceId(workspace).setCode("billing").setName("Billing")
                .build();
        var made = setup(owner).createInbox(create);
        assertThat(made.getCreated()).isTrue();
        assertThat(setup(owner).createInbox(create).getCreated()).isFalse();
        same(made.getInbox(), staff("POST", "/inboxes", "{\"code\":\"billing\",\"name\":\"Billing\"}"));

        var updated = setup(owner).updateInbox(UpdateInboxRequest.newBuilder().setWorkspaceId(workspace)
                .setInboxId(made.getInbox().getId()).setName("Money").setStatus(InboxStatus.INBOX_STATUS_INACTIVE)
                .build());
        assertThat(updated.getInbox().getStatus()).isEqualTo(InboxStatus.INBOX_STATUS_INACTIVE);
        same(updated.getInbox(), staff("PATCH", "/inboxes/" + made.getInbox().getId(), "{}"));
        same(setup(owner).listInboxes(ListInboxesRequest.newBuilder().setWorkspaceId(workspace).build()),
                staff("GET", "/inboxes", null));

        var site = setup(owner).createWidgetSite(CreateWidgetSiteRequest.newBuilder().setWorkspaceId(workspace)
                .setInboxId(inbox).setName("Second").addAllowedOrigins(SHOP).setAllowAnonymous(false).build())
                .getWidgetSite();
        assertThat(items(staff("GET", "/widget-sites", null))).anySatisfy(item -> same(site, item));
        var changed = setup(owner).updateWidgetSite(UpdateWidgetSiteRequest.newBuilder().setWorkspaceId(workspace)
                .setSiteId(site.getId()).setName("Renamed").setEnabled(false).setAllowAnonymous(true)
                .setAllowedOrigins(AllowedOrigins.newBuilder().addOrigins("http://localhost:3000")).build())
                .getWidgetSite();
        same(changed, staff("PATCH", "/widget-sites/" + site.getId(), "{}"));
        assertThat(changed.getAllowedOriginsList()).containsExactly("http://localhost:3000");
        same(setup(owner).listWidgetSites(ListWidgetSitesRequest.newBuilder().setWorkspaceId(workspace).build()),
                staff("GET", "/widget-sites", null));
    }

    @Test
    void agentsOffersAndConversationsAnswerWhatRestAnswers() {
        Person agent = member("MEMBER");

        var enrolled = agents(owner).enrolAgent(EnrolAgentRequest.newBuilder().setWorkspaceId(workspace)
                .setUserId(agent.userId()).setMaxConcurrent(5).build());
        same(enrolled.getAgent(), staff("PUT", "/agents/" + agent.userId(), "{\"maxConcurrent\":5}"));
        var joined = agents(owner).setInboxAgent(SetInboxAgentRequest.newBuilder().setWorkspaceId(workspace)
                .setInboxId(inbox).setUserId(agent.userId()).setEnabled(true).build());
        same(joined.getAgent(), staff("PUT", "/inboxes/" + inbox + "/agents/" + agent.userId(),
                "{\"enabled\":true}"));

        String clientSession = UUID.randomUUID().toString();
        var lease = agents(agent).heartbeat(HeartbeatRequest.newBuilder().setClientSessionId(clientSession).build());
        var restLease = rest("PUT", ME + "/sessions/" + clientSession, agent, tenant, null);
        assertThat(json(lease).keySet()).isEqualTo(restLease.body().keySet());
        assertThat(lease.getClientSessionId()).isEqualTo(restLease.body().get("clientSessionId"));
        assertThat(lease.getLeaseExpiresAt().getSeconds()).isPositive();

        var available = agents(agent).setMyStatus(SetMyStatusRequest.newBuilder()
                .setStatus(AgentStatus.AGENT_STATUS_AVAILABLE).build());
        same(available.getAgent(), rest("PUT", ME + "/status", agent, tenant, "{\"status\":\"AVAILABLE\"}"));
        same(agents(agent).getMyAgent(GetMyAgentRequest.getDefaultInstance()).getAgent(),
                rest("GET", ME, agent, tenant, null));
        same(agents(owner).listAgents(ListAgentsRequest.newBuilder().setWorkspaceId(workspace).build()),
                staff("GET", "/agents", null));

        // ---- waiting, offered, declined, claimed ----
        String first = conversation(visitor());
        var queueOf = ListQueueRequest.newBuilder().setWorkspaceId(workspace).setInboxId(inbox).build();
        var waiting = assignments(agent).listQueue(queueOf);
        assertThat(waiting.getItemsList()).singleElement()
                .satisfies(entry -> assertThat(entry.getStatus()).isEqualTo(QueueEntryStatus.QUEUE_ENTRY_STATUS_WAITING));
        same(waiting, rest("GET", chat("/inboxes/" + inbox + "/queue"), agent, tenant, null));

        dispatcher.tick();
        var offers = agents(agent).listMyOffers(ListMyOffersRequest.getDefaultInstance());
        assertThat(offers.getItemsCount()).isEqualTo(1);
        same(offers, rest("GET", ME + "/offers", agent, tenant, null));
        String offer = offers.getItems(0).getId();
        var declined = assignments(agent).declineAssignment(DeclineAssignmentRequest.newBuilder()
                .setWorkspaceId(workspace).setAssignmentId(offer).build());
        assertThat(declined.getAssignment().getStatus()).isEqualTo(AssignmentStatus.ASSIGNMENT_STATUS_DECLINED);
        same(declined.getAssignment(),
                rest("POST", chat("/assignments/" + offer + "/decline"), agent, tenant, null));

        String entry = waiting.getItems(0).getId();
        var claimed = assignments(agent).claimQueueEntry(ClaimQueueEntryRequest.newBuilder()
                .setWorkspaceId(workspace).setEntryId(entry).build());
        same(claimed.getAssignment(), rest("POST", chat("/queue-entries/" + entry + "/claim"), agent, tenant, null));

        // ---- offered and accepted ----
        String id = conversation(visitor());
        dispatcher.tick();
        String second = agents(agent).listMyOffers(ListMyOffersRequest.getDefaultInstance()).getItems(0).getId();
        var accepted = assignments(agent).acceptAssignment(AcceptAssignmentRequest.newBuilder()
                .setWorkspaceId(workspace).setAssignmentId(second).build());
        assertThat(accepted.getAssignment().getStatus()).isEqualTo(AssignmentStatus.ASSIGNMENT_STATUS_ACTIVE);
        same(accepted.getAssignment(),
                rest("POST", chat("/assignments/" + second + "/accept"), agent, tenant, null));
        var mine = agents(agent).listMyConversations(ListMyConversationsRequest.getDefaultInstance());
        assertThat(mine.getItemsList()).extracting(Conversation::getId).contains(id, first);
        same(mine, rest("GET", ME + "/conversations", agent, tenant, null));

        // ---- the conversation ----
        String clientMessage = UUID.randomUUID().toString();
        var send = SendMessageRequest.newBuilder().setWorkspaceId(workspace).setConversationId(id)
                .setClientMessageId(clientMessage).setBody("Hi there").build();
        var sent = conversations(agent).sendMessage(send);
        assertThat(sent.getCreated()).isTrue();
        assertThat(conversations(agent).sendMessage(send).getCreated()).isFalse();
        same(sent.getMessage(), rest("POST", chat("/conversations/" + id + "/messages"), agent, tenant,
                "{\"clientMessageId\":\"" + clientMessage + "\",\"body\":\"Hi there\"}"));

        var history = ListMessagesRequest.newBuilder().setWorkspaceId(workspace).setConversationId(id).build();
        same(conversations(agent).listMessages(history),
                rest("GET", chat("/conversations/" + id + "/messages"), agent, tenant, null));
        var newest = conversations(agent).listMessages(history.toBuilder().setBeforeSeq(100).setLimit(1).build());
        assertThat(newest.getHasMore()).isTrue();
        same(newest, rest("GET", chat("/conversations/" + id + "/messages?beforeSeq=100&limit=1"), agent, tenant,
                null));
        same(conversations(agent).listMessages(history.toBuilder().setAfterSeq(1).build()),
                rest("GET", chat("/conversations/" + id + "/messages?afterSeq=1"), agent, tenant, null));

        same(conversations(agent).setReadCursor(SetReadCursorRequest.newBuilder().setWorkspaceId(workspace)
                        .setConversationId(id).setLastReadSeq(1).build()),
                rest("PUT", chat("/conversations/" + id + "/read-cursor"), agent, tenant, "{\"lastReadSeq\":1}"));
        same(conversations(agent).setDeliveredCursor(SetDeliveredCursorRequest.newBuilder()
                        .setWorkspaceId(workspace).setConversationId(id).setLastDeliveredSeq(2).build()),
                rest("PUT", chat("/conversations/" + id + "/delivered-cursor"), agent, tenant,
                        "{\"lastDeliveredSeq\":2}"));
        assertThat(conversations(agent).setTyping(SetTypingRequest.newBuilder().setWorkspaceId(workspace)
                .setConversationId(id).setTyping(true).build())).isEqualTo(SetTypingResponse.getDefaultInstance());
        assertThat(rest("POST", chat("/conversations/" + id + "/typing"), agent, tenant, "{\"typing\":true}")
                .status()).isEqualTo(204);

        var get = GetConversationRequest.newBuilder().setWorkspaceId(workspace).setConversationId(id).build();
        same(conversations(agent).getConversation(get).getConversation(),
                rest("GET", chat("/conversations/" + id), agent, tenant, null));
        var all = ListConversationsRequest.newBuilder().setWorkspaceId(workspace).build();
        assertThat(conversations(owner).listConversations(all).getItemsCount()).isEqualTo(2);
        same(conversations(owner).listConversations(all), staff("GET", "/conversations", null));
        same(conversations(owner).listConversations(all.toBuilder()
                        .setLifecycle(ConversationLifecycle.CONVERSATION_LIFECYCLE_OPEN).setInboxId(inbox)
                        .setLimit(1).setBeforeId(id).build()),
                staff("GET", "/conversations?lifecycle=OPEN&inboxId=" + inbox + "&limit=1&beforeId=" + id, null));

        // ---- realtime ----
        var token = ChatRealtimeServiceGrpc.newBlockingStub(channel);
        var live = as(token, agent, tenant).createRealtimeToken(CreateRealtimeTokenRequest.getDefaultInstance());
        var restLive = rest("POST", ME + "/realtime/token", agent, tenant, null);
        assertThat(restLive.status()).as(restLive.text()).isEqualTo(200);
        assertThat(json(live).keySet()).isEqualTo(restLive.body().keySet());
        assertThat(live.getChannelsList()).isNotEmpty().isEqualTo(restLive.body().get("channels"));
        assertThat(live.getEndpoint()).isEqualTo(restLive.body().get("endpoint"));
        assertThat(live.getToken().split("\\.")).hasSize(3);

        // ---- transfer, close, leave ----
        String billing = created(chat("/inboxes"), "{\"code\":\"billing\",\"name\":\"Billing\"}");
        var moved = conversations(agent).transferConversation(TransferConversationRequest.newBuilder()
                .setWorkspaceId(workspace).setConversationId(id).setToInboxId(billing).build()).getConversation();
        assertThat(moved.getInboxId()).isEqualTo(billing);
        same(moved, rest("GET", chat("/conversations/" + id), agent, tenant, null));

        var closed = conversations(owner).closeConversation(CloseConversationRequest.newBuilder()
                .setWorkspaceId(workspace).setConversationId(first).build()).getConversation();
        assertThat(closed.getLifecycle()).isEqualTo(ConversationLifecycle.CONVERSATION_LIFECYCLE_CLOSED);
        same(closed, staff("POST", "/conversations/" + first + "/close", null));

        assertThat(agents(agent).disconnect(DisconnectRequest.newBuilder().setClientSessionId(clientSession).build()))
                .isEqualTo(DisconnectResponse.getDefaultInstance());
        var gone = agents(agent).getMyAgent(GetMyAgentRequest.getDefaultInstance()).getAgent();
        assertThat(gone.getConnected()).isFalse();
        same(gone, rest("GET", ME, agent, tenant, null));
    }

    @Test
    void refusesWhatRestRefuses() {
        Person agent = member("MEMBER");
        staff("PUT", "/agents/" + agent.userId(), "{\"maxConcurrent\":3}");
        Person other = member("MEMBER");
        staff("PUT", "/agents/" + other.userId(), "{\"maxConcurrent\":3}");
        staff("PUT", "/inboxes/" + inbox + "/agents/" + agent.userId(), "{\"enabled\":true}");
        rest("PUT", ME + "/sessions/" + UUID.randomUUID(), agent, tenant, null);
        rest("PUT", ME + "/status", agent, tenant, "{\"status\":\"AVAILABLE\"}");
        String id = conversation(visitor());
        dispatcher.tick();
        String offer = agents(agent).listMyOffers(ListMyOffersRequest.getDefaultInstance()).getItems(0).getId();
        var accept = AcceptAssignmentRequest.newBuilder().setWorkspaceId(workspace).setAssignmentId(offer).build();

        // Another agent's offer does not exist, and only the assignee writes
        refusedAs("NOT_FOUND", rest("POST", chat("/assignments/" + offer + "/accept"), other, tenant, null),
                () -> assignments(other).acceptAssignment(accept));
        var send = SendMessageRequest.newBuilder().setWorkspaceId(workspace).setConversationId(id)
                .setClientMessageId(UUID.randomUUID().toString()).setBody("x").build();
        refusedAs("DENIED", post(agent, id, "x"), () -> conversations(agent).sendMessage(send));
        assignments(agent).acceptAssignment(accept);
        String long_ = "x".repeat(8193);
        refusedAs("TOO_LARGE", post(agent, id, long_),
                () -> conversations(agent).sendMessage(send.toBuilder().setBody(long_).build()));

        // ---- invalid input, one per validated record ----
        var inboxRequest = CreateInboxRequest.newBuilder().setWorkspaceId(workspace).setCode("ok-code").setName("N");
        invalid(() -> setup(owner).createInbox(inboxRequest.clone().setCode("Bad Code").build()));
        var update = UpdateInboxRequest.newBuilder().setWorkspaceId(workspace).setInboxId(inbox);
        invalid(() -> setup(owner).updateInbox(update.clone().setName("  ").build()));
        invalid(() -> setup(owner).updateInbox(update.clone().setStatus(InboxStatus.INBOX_STATUS_UNSPECIFIED).build()));
        invalid(() -> setup(owner).updateInbox(update.clone().setStatusValue(99).build()));
        var siteRequest = CreateWidgetSiteRequest.newBuilder().setWorkspaceId(workspace).setInboxId(inbox)
                .setName("S").setAllowAnonymous(true);
        invalid(() -> setup(owner).createWidgetSite(siteRequest.build()));
        invalid(() -> setup(owner).createWidgetSite(siteRequest.clone().addAllowedOrigins("*").build()));
        invalid(() -> setup(owner).createWidgetSite(siteRequest.clone().addAllowedOrigins(SHOP)
                .clearAllowAnonymous().build()));
        invalid(() -> setup(owner).updateWidgetSite(UpdateWidgetSiteRequest.newBuilder().setWorkspaceId(workspace)
                .setSiteId(UUID.randomUUID().toString()).setAllowedOrigins(AllowedOrigins.getDefaultInstance())
                .build()));
        invalid(() -> agents(agent).setMyStatus(SetMyStatusRequest.getDefaultInstance()));
        var enrol = EnrolAgentRequest.newBuilder().setWorkspaceId(workspace).setUserId(agent.userId());
        invalid(() -> agents(owner).enrolAgent(enrol.build()));
        invalid(() -> agents(owner).enrolAgent(enrol.clone().setMaxConcurrent(51).build()));
        invalid(() -> agents(owner).setInboxAgent(SetInboxAgentRequest.newBuilder().setWorkspaceId(workspace)
                .setInboxId(inbox).setUserId(agent.userId()).build()));
        invalid(() -> agents(agent).heartbeat(HeartbeatRequest.newBuilder().setClientSessionId("1-1-1-1-1").build()));
        invalid(() -> agents(agent).disconnect(DisconnectRequest.getDefaultInstance()));
        invalid(() -> assignments(agent).listQueue(ListQueueRequest.newBuilder().setWorkspaceId(workspace)
                .setInboxId(inbox).setLimit(101).build()));
        var list = ListConversationsRequest.newBuilder().setWorkspaceId(workspace);
        invalid(() -> conversations(owner).listConversations(list.clone()
                .setLifecycle(ConversationLifecycle.CONVERSATION_LIFECYCLE_UNSPECIFIED).build()));
        invalid(() -> conversations(owner).listConversations(list.clone().setLimit(0).build()));
        var history = ListMessagesRequest.newBuilder().setWorkspaceId(workspace).setConversationId(id);
        invalid(() -> conversations(agent).listMessages(history.clone().setBeforeSeq(-1).build()));
        invalid(() -> conversations(agent).listMessages(history.clone().setBeforeSeq(3).setAfterSeq(1).build()));
        invalid(() -> conversations(agent).sendMessage(send.toBuilder().setBody("  ").build()));
        invalid(() -> conversations(agent).setReadCursor(SetReadCursorRequest.newBuilder().setWorkspaceId(workspace)
                .setConversationId(id).build()));
        invalid(() -> conversations(agent).setDeliveredCursor(SetDeliveredCursorRequest.newBuilder()
                .setWorkspaceId(workspace).setConversationId(id).setLastDeliveredSeq(-1).build()));
        invalid(() -> conversations(agent).setTyping(SetTypingRequest.newBuilder().setWorkspaceId(workspace)
                .setConversationId(id).build()));
        invalid(() -> conversations(agent).transferConversation(TransferConversationRequest.newBuilder()
                .setWorkspaceId(workspace).setConversationId(id).setToInboxId("billing").build()));

        // ---- closed, not a member, another tenant ----
        conversations(agent).closeConversation(CloseConversationRequest.newBuilder().setWorkspaceId(workspace)
                .setConversationId(id).build());
        refusedAs("CONFLICT", post(agent, id, "late"),
                () -> conversations(agent).sendMessage(send.toBuilder().setBody("late").build()));

        var inboxes = ListInboxesRequest.newBuilder().setWorkspaceId(workspace).build();
        Person outsider = api.person();
        refusedAs("DENIED", rest("GET", chat("/inboxes"), outsider, tenant, null),
                () -> setup(outsider).listInboxes(inboxes));
        refusedAs("DENIED", rest("POST", ME + "/realtime/token", outsider, tenant, null),
                () -> as(ChatRealtimeServiceGrpc.newBlockingStub(channel), outsider, tenant)
                        .createRealtimeToken(CreateRealtimeTokenRequest.getDefaultInstance()));
        Person stranger = api.person();
        String theirs = api.tenantOwnedBy(platformAdmin, stranger);
        refusedAs("NOT_FOUND", rest("GET", chat("/inboxes"), stranger, theirs, null),
                () -> as(ChatSetupServiceGrpc.newBlockingStub(channel), stranger, theirs).listInboxes(inboxes));
        refusedAs("NOT_FOUND", rest("GET", chat("/conversations/" + id), stranger, theirs, null),
                () -> as(ChatConversationServiceGrpc.newBlockingStub(channel), stranger, theirs)
                        .getConversation(GetConversationRequest.newBuilder().setWorkspaceId(workspace)
                                .setConversationId(id).build()));
        invalid(() -> as(ChatSetupServiceGrpc.newBlockingStub(channel), owner, null).listInboxes(inboxes));
    }

    // ---- stubs ----

    private ChatSetupServiceGrpc.ChatSetupServiceBlockingStub setup(Person as) {
        return as(ChatSetupServiceGrpc.newBlockingStub(channel), as, tenant);
    }

    private ChatAgentServiceGrpc.ChatAgentServiceBlockingStub agents(Person as) {
        return as(ChatAgentServiceGrpc.newBlockingStub(channel), as, tenant);
    }

    private ChatAssignmentServiceGrpc.ChatAssignmentServiceBlockingStub assignments(Person as) {
        return as(ChatAssignmentServiceGrpc.newBlockingStub(channel), as, tenant);
    }

    private ChatConversationServiceGrpc.ChatConversationServiceBlockingStub conversations(Person as) {
        return as(ChatConversationServiceGrpc.newBlockingStub(channel), as, tenant);
    }

    // ---- REST setup ----

    private String chat(String path) {
        return "/api/v1/chat/workspaces/" + workspace + path;
    }

    private Rest staff(String method, String path, String body) {
        var reply = rest(method, chat(path), owner, tenant, body);
        assertThat(reply.status()).as(reply.text()).isIn(200, 201);
        return reply;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Rest reply) {
        return (List<Map<String, Object>>) reply.body().get("items");
    }

    private Rest post(Person agent, String conversation, String body) {
        return rest("POST", chat("/conversations/" + conversation + "/messages"), agent, tenant,
                "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"body\":\"" + body + "\"}");
    }

    private String created(String path, String body) {
        var reply = send("POST", path, body, "Authorization", "Bearer " + owner.token(), "X-Tenant-ID", tenant,
                "Idempotency-Key", "key-" + UUID.randomUUID());
        assertThat(reply.status()).as(reply.text()).isIn(200, 201);
        return (String) reply.body().get("id");
    }

    private void add(String unit, Person person, String role) {
        var reply = rest("POST", "/api/v1/" + unit + "/memberships", owner, tenant,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"" + role + "\"}");
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
    }

    private Person member(String role) {
        Person person = api.person();
        assertThat(rest("POST", "/api/v1/memberships", owner, tenant,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"MEMBER\"}").status()).isEqualTo(200);
        add("organizations/" + organization, person, "MEMBER");
        add("workspaces/" + workspace, person, role);
        return person;
    }

    /** The session token of a new anonymous visitor. */
    private String visitor() {
        var reply = send("POST", "/api/v1/chat/widget/bootstrap",
                "{\"widgetKey\":\"" + widgetKey + "\",\"displayName\":\"Vera\"}", "Origin", SHOP);
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return (String) reply.body().get("sessionToken");
    }

    private String conversation(String session) {
        var reply = send("POST", "/api/v1/chat/widget/conversations",
                "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"body\":\"Hello\",\"subject\":\"Order\"}",
                "Origin", SHOP, "X-Chat-Session", session);
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return (String) reply.body().get("id");
    }
}
