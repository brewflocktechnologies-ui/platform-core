package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.tenant.TenantSession;
import io.nats.client.Connection;
import io.nats.client.Message;
import io.nats.client.Nats;
import io.nats.client.Subscription;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The chat module end to end inside one JVM, against real PostgreSQL (non-superuser, so row-level
 * security applies), NATS JetStream and Centrifugo. Every command goes over HTTP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Closes the application while its containers are still up; Testcontainers removes them when the JVM ends
@DirtiesContext
// Boot switches telemetry off in tests unless asked
@AutoConfigureMetrics
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class ChatIT {
    private static final String API_KEY = "it-api-key";
    private static final String TOKEN_SECRET = "it-token-secret-long-enough-for-hs256-signing";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration SOON = Duration.ofSeconds(20);

    private static PlatformDatabase database;
    private static JdbcTemplate admin;
    private static GenericContainer<?> nats;
    private static GenericContainer<?> centrifugo;
    private static final int METRICS_PORT = TestSocketUtils.findAvailableTcpPort();

    @Autowired
    private Router router;
    @Autowired
    private ChatStore store;
    @Autowired
    private TenantSession tenantSession;
    @Autowired
    private TransactionTemplate tx;
    @Value("${local.server.port}")
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startContainers() {
        database = PlatformDatabase.start();
        admin = database.admin();
        nats = new GenericContainer<>("nats:2-alpine").withCommand("-js").withExposedPorts(4222)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
        centrifugo = new GenericContainer<>("centrifugo/centrifugo:v6")
                .withCommand("centrifugo")
                .withEnv("CENTRIFUGO_HTTP_API_KEY", API_KEY)
                .withEnv("CENTRIFUGO_CLIENT_TOKEN_HMAC_SECRET_KEY", TOKEN_SECRET)
                .withEnv("CENTRIFUGO_CHANNEL_NAMESPACES", "[{\"name\":\"chat\"}]")
                .withEnv("CENTRIFUGO_HEALTH_ENABLED", "true")
                .withExposedPorts(8000)
                .waitingFor(Wait.forHttp("/health").forPort(8000));
        nats.start();
        centrifugo.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> database.container().getJdbcUrl());
        registry.add("spring.datasource.username", () -> PlatformDatabase.APP_ROLE);
        registry.add("spring.datasource.password", () -> PlatformDatabase.APP_PASSWORD);
        registry.add("app.security.admin.password", () -> "it-admin-password");
        registry.add("app.chat.local-identities", () -> "true");
        registry.add("app.chat.nats-url", () -> "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222));
        registry.add("app.chat.centrifugo-api-url", () -> centrifugoUrl("http"));
        registry.add("app.chat.centrifugo-api-key", () -> API_KEY);
        registry.add("app.chat.centrifugo-token-secret", () -> TOKEN_SECRET);
        registry.add("app.chat.routing-delay-ms", () -> "200");
        registry.add("app.chat.relay-delay-ms", () -> "200");
        registry.add("app.metrics.port", () -> METRICS_PORT);
    }

    @Test
    void conversationsQueueUntilAgentsComeOnlineAndCapacityIsEnforced() {
        Shop shop = shop();
        UUID first = agent(shop, 1);
        UUID second = agent(shop, 1);
        Visitor one = start(shop, "Ana", "Hello");
        Visitor two = start(shop, "Ben", "Hi");
        Visitor three = start(shop, "Cal", "Anyone?");

        assertThat(shop.call("GET", "/chat/agent/queue", first, null).size()).isEqualTo(3);
        assertThat(assignmentStatus(one)).isEqualTo("QUEUED");

        shop.online(first);
        shop.online(second);

        await().atMost(SOON).untilAsserted(() -> assertThat(List.of(assignmentStatus(one), assignmentStatus(two)))
                .containsOnly("ASSIGNED"));
        assertThat(assignmentStatus(three)).isEqualTo("QUEUED");
        assertThat(activeCount(first)).isEqualTo(1);
        assertThat(activeCount(second)).isEqualTo(1);

        UUID holder = assignedAgent(one);
        shop.expect(204, "POST", "/chat/agent/conversations/" + one.conversation + "/resolve", holder, null);

        await().atMost(SOON).untilAsserted(() -> assertThat(assignedAgent(three)).isEqualTo(holder));
        assertThat(column("status", one)).isEqualTo("RESOLVED");
        assertThat(activeCount(holder)).isEqualTo(1);
        assertThat(admin.queryForObject("select count(*) from platform.chat_conversation_assignment "
                + "where conversation_id = ? and ended_at is not null and reason = 'RESOLVED'",
                Long.class, one.conversation)).isEqualTo(1);
        assertThat(shop.status(one, "POST", "/messages", message("too late"))).isEqualTo(400);
    }

    @Test
    void messagesAreOrderedIdempotentAndInternalNotesStayWithStaff() {
        Shop shop = shop();
        UUID agent = agent(shop, 5);
        shop.online(agent);
        Visitor visitor = start(shop, "Ana", "Hello");
        await().atMost(SOON).until(() -> "ASSIGNED".equals(assignmentStatus(visitor)));
        String agentMessages = "/chat/agent/conversations/" + visitor.conversation + "/messages";

        UUID clientId = UUID.randomUUID();
        JsonNode sent = shop.call(visitor, "POST", "/messages", Map.of("content", "once", "clientMessageId", clientId));
        JsonNode retried = shop.call(visitor, "POST", "/messages", Map.of("content", "once", "clientMessageId", clientId));
        assertThat(retried.get("id")).isEqualTo(sent.get("id"));

        shop.call("POST", agentMessages, agent, message("public reply"));
        shop.call("POST", agentMessages, agent,
                Map.of("content", "secret note", "clientMessageId", UUID.randomUUID(), "visibility", "INTERNAL"));

        assertThat(contents(shop.call("GET", agentMessages, agent, null)))
                .containsExactly("Hello", "once", "public reply", "secret note");
        assertThat(contents(shop.call(visitor, "GET", "/messages", null)))
                .containsExactly("Hello", "once", "public reply");
        assertThat(contents(shop.call(visitor, "GET", "/messages?after=2", null))).containsExactly("public reply");
    }

    @Test
    void concurrentMessagesGetOneSequenceEach() throws Exception {
        Shop shop = shop();
        Visitor visitor = start(shop, "Ana", "Hello");

        List<Callable<Integer>> sends = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            sends.add(() -> shop.status(visitor, "POST", "/messages", message("burst")));
        }
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (Future<Integer> result : pool.invokeAll(sends)) {
                assertThat(result.get()).isEqualTo(200);
            }
        }

        assertThat(admin.queryForList(
                "select sequence_no from platform.chat_message where conversation_id = ? order by sequence_no",
                Long.class, visitor.conversation))
                .containsExactlyElementsOf(LongStream.rangeClosed(1, 21).boxed().toList());
    }

    @Test
    void concurrentRoutingNeverExceedsCapacityOrAssignsTwice() throws Exception {
        Shop shop = shop();
        List<UUID> agents = List.of(agent(shop, 2), agent(shop, 2), agent(shop, 2));
        for (int i = 0; i < 12; i++) {
            start(shop, "Visitor " + i, "Hello");
        }
        admin.update("update platform.chat_agent_profile set availability = 'ONLINE' where tenant_id = ?", shop.tenant);

        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Integer>> sweeps = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                sweeps.add(() -> router.route(shop.tenant));
            }
            pool.invokeAll(sweeps);
        }

        await().atMost(SOON).until(() -> agents.stream().mapToInt(ChatIT::activeCount).sum() == 6);
        assertThat(agents).allSatisfy(agent -> assertThat(activeCount(agent)).isEqualTo(2));
        assertThat(admin.queryForObject("select count(*) from platform.chat_conversation_assignment "
                + "where tenant_id = ? and ended_at is null", Long.class, shop.tenant)).isEqualTo(6);
        assertThat(admin.queryForObject("select count(*) from platform.chat_queue_entry "
                + "where tenant_id = ? and state = 'WAITING'", Long.class, shop.tenant)).isEqualTo(6);
    }

    @Test
    void anotherTenantOrAnotherVisitorCannotReachAConversation() {
        Shop a = shop();
        Shop b = shop();
        UUID agentB = agent(b, 5);
        Visitor mine = start(a, "Ana", "private");
        Visitor neighbour = start(a, "Ben", "hello");
        Visitor foreign = start(b, "Cal", "hello");
        String path = "/chat/visitor/conversations/" + mine.conversation + "/messages";

        // another visitor of the same tenant
        assertThat(send(a.key, "GET", path, "X-Visitor-Token", neighbour.token, null).statusCode()).isEqualTo(404);
        // a visitor or agent of another tenant, whichever tenant key they send
        assertThat(send(b.key, "GET", path, "X-Visitor-Token", foreign.token, null).statusCode()).isEqualTo(404);
        assertThat(send(b.key, "GET", path, "X-Visitor-Token", mine.token, null).statusCode()).isEqualTo(403);
        assertThat(b.status("GET", "/chat/agent/conversations/" + mine.conversation + "/messages", agentB, null))
                .isEqualTo(404);
        assertThat(a.status("GET", "/chat/agent/me", agentB, null)).isEqualTo(404);
        assertThat(contents(b.call("GET", "/chat/agent/conversations/" + foreign.conversation + "/messages", agentB, null)))
                .containsExactly("hello");
        assertThat(send(a.key, "GET", path, "X-Visitor-Token", "wrong", null).statusCode()).isEqualTo(403);
    }

    @Test
    void eventsReachTheRightBrowsersThroughJetStreamAndCentrifugo() throws Exception {
        Shop shop = shop();
        UUID agent = agent(shop, 5);
        Visitor visitor = start(shop, "Ana", "Hello");
        Browser customer = Browser.connect(shop.call(visitor, "GET", "/realtime-token", null).get("token").asString());
        Browser desk = Browser.connect(shop.call("GET", "/chat/agent/realtime-token", agent, null).get("token").asString());

        shop.online(agent);
        customer.awaitEvent("chat.conversation.assigned");
        desk.awaitEvent("chat.conversation.assigned");

        String agentMessages = "/chat/agent/conversations/" + visitor.conversation + "/messages";
        String note = shop.call("POST", agentMessages, agent,
                Map.of("content", "note", "clientMessageId", UUID.randomUUID(), "visibility", "INTERNAL"))
                .get("id").asString();
        String reply = shop.call("POST", agentMessages, agent, message("for you")).get("id").asString();
        String question = shop.call(visitor, "POST", "/messages", message("thanks")).get("id").asString();

        desk.awaitMessage(question);
        customer.awaitMessage(reply);
        customer.awaitMessage(question);
        assertThat(customer.seen.stream().map(e -> e.path("data").path("messageId").asString(""))).doesNotContain(note);
        assertThat(customer.seen).allSatisfy(event -> assertThat(event.has("channels")).isFalse());
    }

    @Test
    void anOutageOfNatsOrCentrifugoLosesNothing() {
        Shop shop = shop();
        Visitor visitor = start(shop, "Ana", "Hello");
        await().atMost(SOON).until(() -> unprocessed(shop) == 0);

        pause(nats);
        try {
            assertThat(shop.status(visitor, "POST", "/messages", message("while NATS is down"))).isEqualTo(200);
            assertThat(admin.queryForObject("select count(*) from platform.chat_outbox_event "
                    + "where tenant_id = ? and published_at is null", Long.class, shop.tenant)).isEqualTo(1);
        } finally {
            unpause(nats);
        }
        await().atMost(Duration.ofSeconds(60)).until(() -> unprocessed(shop) == 0);

        pause(centrifugo);
        try {
            assertThat(shop.status(visitor, "POST", "/messages", message("while Centrifugo is down"))).isEqualTo(200);
        } finally {
            unpause(centrifugo);
        }
        await().atMost(Duration.ofSeconds(90)).until(() -> unprocessed(shop) == 0);
        assertThat(contents(shop.call(visitor, "GET", "/messages", null)))
                .containsExactly("Hello", "while NATS is down", "while Centrifugo is down");
    }

    @Test
    void anAbandonedReservationGoesBackToTheQueue() {
        Shop shop = shop();
        Visitor visitor = start(shop, "Ana", "Hello");
        admin.update("update platform.chat_queue_entry set state = 'RESERVED', reserved_until = now() - interval '1 minute' "
                + "where conversation_id = ?", visitor.conversation);

        router.route(shop.tenant);

        assertThat(admin.queryForObject("select state from platform.chat_queue_entry where conversation_id = ?",
                String.class, visitor.conversation)).isEqualTo("WAITING");
    }

    @Test
    void anUnassignedConversationGoesBackToTheQueue() {
        Shop shop = shop();
        UUID agent = agent(shop, 5);
        shop.online(agent);
        Visitor visitor = start(shop, "Ana", "Hello");
        await().atMost(SOON).until(() -> "ASSIGNED".equals(assignmentStatus(visitor)));
        shop.call("PUT", "/chat/agent/status", agent, Map.of("availability", "OFFLINE"));

        ok(send(shop.key, "POST", "/allocation/unassign?conversationId=" + visitor.conversation, null, null, null));

        assertThat(shop.call("GET", "/chat/agent/queue", agent, null).size()).isEqualTo(1);
        assertThat(assignmentStatus(visitor)).isEqualTo("QUEUED");
        shop.online(agent);
        await().atMost(SOON).until(() -> agent.equals(assignedAgent(visitor)));
    }

    @Test
    void aFullBacklogInOneInboxDoesNotStarveAnother() {
        Shop shop = shop();
        backlogWithoutAgents(shop, 150);
        UUID agent = agent(shop, 1);
        shop.online(agent);

        Visitor visitor = start(shop, "Ana", "Hello");

        await().atMost(SOON).until(() -> agent.equals(assignedAgent(visitor)));
    }

    @Test
    void anInboxWithoutAQueueDoesNotAcceptConversations() {
        Shop shop = shop();
        admin.update("delete from platform.chat_queue where tenant_id = ?", shop.tenant);

        HttpResponse<String> response = send(shop.key, "POST", "/chat/visitor/conversations", null, null,
                Map.of("inboxId", shop.inbox, "displayName", "Ana", "message", "Hello",
                        "clientMessageId", UUID.randomUUID()));

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void aVisitorLearnsNothingAboutStaffAndOnlyTheAssigneeActs() {
        Shop shop = shop();
        UUID agent = agent(shop, 5);
        shop.online(agent);
        Visitor visitor = start(shop, "Ana", "Hello");
        await().atMost(SOON).until(() -> "ASSIGNED".equals(assignmentStatus(visitor)));
        UUID colleague = agent(shop, 5);
        String conversation = "/chat/agent/conversations/" + visitor.conversation;
        shop.call("POST", conversation + "/messages", agent, message("hi"));

        assertThat(shop.call(visitor, "GET", "", null).toString()).doesNotContain(agent.toString());
        assertThat(shop.call(visitor, "GET", "/messages", null).toString()).doesNotContain(agent.toString());
        shop.expect(403, "POST", conversation + "/messages", colleague, message("not mine"));
        shop.expect(403, "POST", conversation + "/resolve", colleague, null);
    }

    @Test
    void aFailedPublicationWaitsForItsRetryAndADeliveredEventIsRemembered() {
        Shop shop = shop();
        UUID agent = agent(shop, 1);
        UUID event = UUID.randomUUID();

        // One transaction that is rolled back, so the relay never sees the row
        tx.executeWithoutResult(status -> {
            tenantSession.apply(shop.tenant);
            store.insertOutbox(shop.tenant, event, "chat.conversation.created", UUID.randomUUID(), "{}");
            store.markPublishFailed(shop.tenant, event, Instant.now().plusSeconds(3600));
            assertThat(store.lockPendingOutbox(shop.tenant, 10)).isEmpty();
            store.recordProcessed(shop.tenant, "test", event);
            assertThat(store.isProcessed(shop.tenant, "test", event)).isTrue();
            assertThat(store.findAssignedTo(shop.tenant, agent, 10)).isEmpty();
            status.setRollbackOnly();
        });
    }

    // Over real HTTP, because the status goes through the error dispatch that MockMvc does not perform
    @Test
    void aWriteWithoutACsrfTokenIsForbiddenNotUnauthorized() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat/visitor/conversations"))
                .header("X-Tenant-Key", "any").POST(HttpRequest.BodyPublishers.noBody()).build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    // PostgreSQL cannot store NUL: it must be refused as bad input, not as a conflict to retry
    @Test
    void textWithANulCharacterIsABadRequest() {
        Shop shop = shop();
        Visitor visitor = start(shop, "Ana", "Hello");

        assertThat(shop.status(visitor, "POST", "/messages", message("a\u0000b"))).isEqualTo(400);
        assertThat(send(shop.key, "POST", "/chat/visitor/conversations", null, null,
                Map.of("inboxId", shop.inbox, "displayName", "a\u0000b", "message", "Hello",
                        "clientMessageId", UUID.randomUUID())).statusCode()).isEqualTo(400);
    }

    // The relay runs later on another thread: the trace has to travel in the outbox row and the NATS headers
    @Test
    void theRequestsTraceFollowsItsEventThroughTheOutboxAndNats(CapturedOutput output) throws Exception {
        Shop shop = shop();
        Visitor visitor = start(shop, "Ana", "Hello");
        String traceId = "0af7651916cd43dd8448eb211c80319c";
        try (Connection connection = Nats.connect("nats://" + nats.getHost() + ":" + nats.getMappedPort(4222))) {
            Subscription events = connection.subscribe("chat.events." + shop.tenant + ".>");
            connection.flush(SOON);

            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/chat/visitor/conversations/" + visitor.conversation + "/messages"))
                    .header("X-Tenant-Key", shop.key).header("X-Visitor-Token", visitor.token)
                    .header("Cookie", "XSRF-TOKEN=it").header("X-XSRF-TOKEN", "it")
                    .header("Content-Type", "application/json")
                    .header("traceparent", "00-" + traceId + "-b7ad6b7169203331-01")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(message("PRIVATE-TEXT-MARKER"))))
                    .build();
            ok(http.send(request, HttpResponse.BodyHandlers.ofString()));

            await().atMost(SOON).untilAsserted(() -> {
                Message event = events.nextMessage(Duration.ofSeconds(1));
                assertThat(event).isNotNull();
                assertThat(event.getHeaders().getFirst("traceparent")).contains(traceId);
            });
        }
        await().atMost(SOON).until(() -> unprocessed(shop) == 0);
        assertThat(output).doesNotContain("PRIVATE-TEXT-MARKER");
    }

    @Test
    void metricsAreScrapedOnTheirOwnPortOnly() {
        Shop shop = shop();
        start(shop, "Ana", "Hello");
        await().atMost(SOON).until(() -> unprocessed(shop) == 0);

        await().atMost(SOON).untilAsserted(() -> {
            HttpResponse<String> scrape = get("http://localhost:" + METRICS_PORT + "/actuator/prometheus");
            assertThat(scrape.statusCode()).isEqualTo(200);
            assertThat(scrape.body()).contains("http_server_requests_seconds_bucket", "jvm_memory_used_bytes",
                    "hikaricp_connections_pending", "chat_event_publish_seconds_count", "chat_event_deliver_seconds_count");
        });
        assertThat(get("http://localhost:" + port + "/actuator/prometheus").statusCode()).isEqualTo(401);
    }

    // ---- HTTP ----

    private HttpResponse<String> get(String url) {
        try {
            return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private final class Shop {
        final UUID tenant = UUID.randomUUID();
        final UUID inbox = UUID.randomUUID();
        final String key = "t-" + tenant;

        void online(UUID agent) {
            call("PUT", "/chat/agent/status", agent, Map.of("availability", "ONLINE"));
        }

        JsonNode call(String method, String path, UUID agent, Object body) {
            return ok(send(key, method, path, "X-Agent-Id", agent.toString(), body));
        }

        JsonNode call(Visitor visitor, String method, String suffix, Object body) {
            return ok(send(key, method, "/chat/visitor/conversations/" + visitor.conversation + suffix,
                    "X-Visitor-Token", visitor.token, body));
        }

        int status(String method, String path, UUID agent, Object body) {
            return send(key, method, path, "X-Agent-Id", agent.toString(), body).statusCode();
        }

        int status(Visitor visitor, String method, String suffix, Object body) {
            return send(key, method, "/chat/visitor/conversations/" + visitor.conversation + suffix,
                    "X-Visitor-Token", visitor.token, body).statusCode();
        }

        void expect(int status, String method, String path, UUID agent, Object body) {
            assertThat(status(method, path, agent, body)).isEqualTo(status);
        }
    }

    private record Visitor(UUID conversation, String token) {
    }

    private static JsonNode ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isBetween(200, 299);
        return response.body().isEmpty() ? null : JSON.readTree(response.body());
    }

    private HttpResponse<String> send(String tenantKey, String method, String path, String header, String value,
                                      Object body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Tenant-Key", tenantKey)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (!"GET".equals(method)) {
            request.header("Cookie", "XSRF-TOKEN=it").header("X-XSRF-TOKEN", "it");
        }
        if (header != null) {
            request.header(header, value);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Visitor start(Shop shop, String name, String text) {
        JsonNode started = ok(send(shop.key, "POST", "/chat/visitor/conversations", null, null,
                Map.of("inboxId", shop.inbox, "displayName", name, "message", text,
                        "clientMessageId", UUID.randomUUID())));
        return new Visitor(UUID.fromString(started.get("conversationId").asString()),
                started.get("visitorToken").asString());
    }

    private static Map<String, Object> message(String content) {
        return Map.of("content", content, "clientMessageId", UUID.randomUUID());
    }

    private static List<String> contents(JsonNode messages) {
        return messages.valueStream().map(m -> m.get("content").asString()).toList();
    }

    // ---- seed and inspect, as superuser ----

    private Shop shop() {
        Shop shop = new Shop();
        UUID channel = UUID.randomUUID();
        UUID workspace = UUID.randomUUID();
        admin.update("insert into platform.tenant (id, tenant_key, name, status, created_by, updated_by) "
                + "values (?, ?, 'Test', 'ACTIVE', 'it', 'it')", shop.tenant, shop.key);
        admin.update("insert into platform.chat_channel (id, tenant_id, workspace_id, name, created_by, updated_by) "
                + "values (?, ?, ?, 'web', 'it', 'it')", channel, shop.tenant, workspace);
        admin.update("insert into platform.chat_inbox (id, tenant_id, workspace_id, channel_id, name, created_by, updated_by) "
                + "values (?, ?, ?, ?, 'support', 'it', 'it')", shop.inbox, shop.tenant, workspace, channel);
        admin.update("insert into platform.chat_queue (tenant_id, inbox_id, name, created_by, updated_by) "
                + "values (?, ?, 'default', 'it', 'it')", shop.tenant, shop.inbox);
        return shop;
    }

    private static UUID agent(Shop shop, int maxActive) {
        UUID agent = UUID.randomUUID();
        admin.update("insert into platform.chat_agent_profile (id, tenant_id, user_id, max_active, created_by, updated_by) "
                + "values (?, ?, ?, ?, 'it', 'it')", agent, shop.tenant, UUID.randomUUID(), maxActive);
        admin.update("insert into platform.chat_inbox_agent (tenant_id, inbox_id, agent_id, created_by, updated_by) "
                + "values (?, ?, ?, 'it', 'it')", shop.tenant, shop.inbox, agent);
        return agent;
    }

    /** A second inbox of the tenant with a queue, many waiting conversations and nobody to take them. */
    private static void backlogWithoutAgents(Shop shop, int count) {
        UUID inbox = UUID.randomUUID();
        UUID queue = UUID.randomUUID();
        UUID contact = UUID.randomUUID();
        admin.update("insert into platform.chat_inbox (id, tenant_id, workspace_id, channel_id, name, created_by, updated_by) "
                + "select ?, tenant_id, workspace_id, channel_id, 'night', 'it', 'it' from platform.chat_inbox where id = ?",
                inbox, shop.inbox);
        admin.update("insert into platform.chat_queue (id, tenant_id, inbox_id, name, created_by, updated_by) "
                + "values (?, ?, ?, 'night', 'it', 'it')", queue, shop.tenant, inbox);
        admin.update("insert into platform.chat_contact (id, tenant_id, display_name, created_by, updated_by) "
                + "values (?, ?, 'Old', 'it', 'it')", contact, shop.tenant);
        admin.update("with c as (insert into platform.chat_conversation (tenant_id, workspace_id, channel_id, inbox_id, "
                + "contact_id, assignment_status, created_by, updated_by) "
                + "select i.tenant_id, i.workspace_id, i.channel_id, i.id, ?, 'QUEUED', 'it', 'it' "
                + "from platform.chat_inbox i, generate_series(1, ?) where i.id = ? returning id, tenant_id) "
                + "insert into platform.chat_queue_entry (tenant_id, queue_id, conversation_id, enqueued_at, created_by, updated_by) "
                + "select tenant_id, ?, id, now() - interval '1 hour', 'it', 'it' from c", contact, count, inbox, queue);
    }

    private static int activeCount(UUID agent) {
        return admin.queryForObject("select active_count from platform.chat_agent_profile where id = ?",
                Integer.class, agent);
    }

    private static String column(String column, Visitor visitor) {
        return admin.queryForObject("select " + column + "::text from platform.chat_conversation where id = ?",
                String.class, visitor.conversation);
    }

    private static String assignmentStatus(Visitor visitor) {
        return column("assignment_status", visitor);
    }

    private static UUID assignedAgent(Visitor visitor) {
        String id = column("assigned_agent_id", visitor);
        return id == null ? null : UUID.fromString(id);
    }

    /** Outbox rows that have not yet made it all the way to Centrifugo. */
    private static long unprocessed(Shop shop) {
        return admin.queryForObject("select count(*) from platform.chat_outbox_event o where o.tenant_id = ? "
                + "and not exists (select 1 from platform.chat_event_consumer_checkpoint c where c.event_id = o.id)",
                Long.class, shop.tenant);
    }

    private static void pause(GenericContainer<?> container) {
        container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
    }

    private static void unpause(GenericContainer<?> container) {
        container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec();
    }

    private static String centrifugoUrl(String scheme) {
        return scheme + "://" + centrifugo.getHost() + ":" + centrifugo.getMappedPort(8000);
    }

    /** A browser as far as Centrifugo can tell: connects with a token and receives pushes. */
    private static final class Browser implements WebSocket.Listener {
        private final LinkedBlockingQueue<JsonNode> events = new LinkedBlockingQueue<>();
        private final List<JsonNode> seen = new ArrayList<>();
        private final LinkedBlockingQueue<Boolean> connected = new LinkedBlockingQueue<>();
        private final StringBuilder partial = new StringBuilder();

        static Browser connect(String token) throws Exception {
            Browser browser = new Browser();
            WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create(centrifugoUrl("ws") + "/connection/websocket"), browser)
                    .get(10, TimeUnit.SECONDS);
            socket.sendText(JSON.writeValueAsString(Map.of("id", 1, "connect", Map.of("token", token))), true);
            assertThat(browser.connected.poll(10, TimeUnit.SECONDS)).as("connected to Centrifugo").isTrue();
            return browser;
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                for (String line : partial.toString().split("\n")) {
                    JsonNode reply = JSON.readTree(line);
                    if (reply.has("connect")) {
                        connected.add(true);
                    } else if (reply.has("push") && reply.get("push").has("pub")) {
                        events.add(reply.get("push").get("pub").get("data"));
                    } else if (reply.isEmpty()) {
                        socket.sendText("{}", true);
                    }
                }
                partial.setLength(0);
            }
            socket.request(1);
            return null;
        }

        void awaitEvent(String type) throws InterruptedException {
            awaitMatching(e -> type.equals(e.path("eventType").asString("")), type);
        }

        void awaitMessage(String messageId) throws InterruptedException {
            awaitMatching(e -> messageId.equals(e.path("data").path("messageId").asString("")), "message " + messageId);
        }

        private void awaitMatching(java.util.function.Predicate<JsonNode> wanted, String what) throws InterruptedException {
            if (seen.stream().anyMatch(wanted)) {
                return;
            }
            long deadline = System.nanoTime() + SOON.toNanos();
            while (System.nanoTime() < deadline) {
                JsonNode event = events.poll(500, TimeUnit.MILLISECONDS);
                if (event != null) {
                    seen.add(event);
                    if (wanted.test(event)) {
                        return;
                    }
                }
            }
            throw new AssertionError("Not received: " + what + ". Received: " + seen);
        }
    }
}
