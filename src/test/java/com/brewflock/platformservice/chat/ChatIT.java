package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Chat over real HTTP on platform-db's schema as the least-privilege role. Each test has its own tenant with
 * one workspace, administered by the owner, one inbox and one widget site open to anonymous visitors.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ChatIT {

    static final String SHOP = "https://shop.example.com";
    static final String WIDGET = "/api/v1/chat/widget";

    record Reply(int status, Map<String, Object> body, String text, HttpHeaders headers) {
        String string(String field) {
            return String.valueOf(body.get(field));
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items() {
            return (List<Map<String, Object>>) body.get("items");
        }
    }

    final JdbcTemplate admin = PlatformDatabase.start().admin();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    ApiClient api;
    Person platformAdmin;
    Person owner;
    String tenant;
    String organization;
    String workspace;
    String inbox;
    String site;
    String widgetKey;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void aWorkspaceWithAWidget() {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
        organization = created(creating("/api/v1/organizations", "Org"));
        add("organizations/" + organization, owner, "ADMIN");
        workspace = workspace();
        add("workspaces/" + workspace, owner, "ADMIN");
        inbox = inbox(workspace, "main");
        Reply widgetSite = site(workspace, inbox, true);
        site = widgetSite.string("id");
        widgetKey = widgetSite.string("publicKey");
    }

    // ---- setup ----

    String workspace() {
        return created(creating("/api/v1/organizations/" + organization + "/workspaces", "W-" + UUID.randomUUID()));
    }

    private Reply creating(String path, String name) {
        return send("POST", path, "{\"name\":\"" + name + "\"}", "Authorization", "Bearer " + owner.token(),
                "X-Tenant-ID", tenant, "Idempotency-Key", "key-" + UUID.randomUUID());
    }

    String inbox(String inWorkspace, String code) {
        return created(staff("POST", chat(inWorkspace, "/inboxes"), owner,
                "{\"code\":\"" + code + "\",\"name\":\"Inbox\"}"));
    }

    Reply site(String inWorkspace, String inInbox, boolean anonymous) {
        Reply reply = staff("POST", chat(inWorkspace, "/widget-sites"), owner, "{\"inboxId\":\"" + inInbox
                + "\",\"name\":\"Shop\",\"allowedOrigins\":[\"" + SHOP + "\"],\"allowAnonymous\":" + anonymous + "}");
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return reply;
    }

    private static String created(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isIn(200, 201);
        return reply.string("id");
    }

    void add(String unit, Person person, String role) {
        Reply reply = staff("POST", "/api/v1/" + unit + "/memberships", owner,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"" + role + "\"}");
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
    }

    /** A new tenant member who belongs to the organization and the workspace with this role. */
    Person member(String inWorkspace, String role) {
        Person person = api.person();
        assertThat(staff("POST", "/api/v1/memberships", owner,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"MEMBER\"}").status()).isEqualTo(200);
        add("organizations/" + organization, person, "MEMBER");
        add("workspaces/" + inWorkspace, person, role);
        return person;
    }

    static String chat(String inWorkspace, String path) {
        return "/api/v1/chat/workspaces/" + inWorkspace + path;
    }

    // ---- calls ----

    Reply staff(String method, String path, Person as, String body) {
        return send(method, path, body, "Authorization", "Bearer " + as.token(), "X-Tenant-ID", tenant);
    }

    /** A customer call from the shop's page. */
    Reply widget(String method, String path, String session, String body) {
        return send(method, WIDGET + path, body, "Origin", SHOP, "X-Chat-Session", session);
    }

    /** Headers as name and value pairs; a null value leaves the header out. */
    Reply send(String method, String path, String body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        for (int i = 0; i < headers.length; i += 2) {
            if (headers[i + 1] != null) {
                request.header(headers[i], headers[i + 1]);
            }
        }
        HttpResponse<String> response = http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        return new Reply(response.statusCode(),
                text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of(), text,
                response.headers());
    }

    // ---- customers ----

    Reply bootstrap(String key, String session, Person signedIn) {
        return send("POST", WIDGET + "/bootstrap", "{\"widgetKey\":\"" + key + "\",\"displayName\":\"Vera\"}",
                "Origin", SHOP, "X-Chat-Session", session,
                "Authorization", signedIn == null ? null : "Bearer " + signedIn.token());
    }

    /** The session token of a new anonymous visitor of the shop. */
    String visitor() {
        Reply reply = bootstrap(widgetKey, null, null);
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return reply.string("sessionToken");
    }

    static String message(UUID clientMessageId, String body) {
        return "{\"clientMessageId\":\"" + clientMessageId + "\",\"body\":\"" + body + "\"}";
    }

    /** The id of a new conversation of this visitor. */
    String conversation(String session) {
        return created(widget("POST", "/conversations", session, message(UUID.randomUUID(), "Hello")));
    }

    /** All at once, on as many virtual threads. */
    static <T> List<T> together(int count, IntFunction<T> call) {
        var futures = new ArrayList<CompletableFuture<T>>();
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            IntStream.range(0, count)
                    .forEach(i -> futures.add(CompletableFuture.supplyAsync(() -> call.apply(i), threads)));
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    long count(String sql, Object... args) {
        return admin.queryForObject(sql, Long.class, args);
    }

    /**
     * What claiming leaves behind, without going through an agent's enrolment.
     */
    void assign(String conversationId, Person agent) {
        admin.update("INSERT INTO platform.chat_agent (tenant_id, user_id) VALUES (?::uuid, ?::uuid) "
                + "ON CONFLICT DO NOTHING", tenant, agent.userId());
        admin.update("INSERT INTO platform.chat_participant (tenant_id, workspace_id, conversation_id, "
                        + "participant_type, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, 'AGENT', ?::uuid)",
                tenant, workspace, conversationId, agent.userId());
        admin.update("INSERT INTO platform.chat_assignment (tenant_id, workspace_id, conversation_id, "
                        + "queue_entry_id, agent_user_id, status, source) SELECT tenant_id, workspace_id, "
                        + "conversation_id, id, ?::uuid, 'ACTIVE', 'MANUAL_PICK' FROM platform.chat_queue_entry "
                        + "WHERE conversation_id = ?::uuid", agent.userId(), conversationId);
        admin.update("UPDATE platform.chat_queue_entry SET status = 'CONSUMED' WHERE conversation_id = ?::uuid",
                conversationId);
        admin.update("UPDATE platform.chat_conversation SET handling_state = 'HUMAN_ACTIVE' WHERE id = ?::uuid",
                conversationId);
        admin.update("UPDATE platform.chat_agent SET active_count = active_count + 1 "
                + "WHERE tenant_id = ?::uuid AND user_id = ?::uuid", tenant, agent.userId());
    }
}
