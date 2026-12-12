package com.brewflock.platformservice.allocation;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs the allocation services against real PostgreSQL with the platform-db schema, connected as a
 * non-superuser so row-level security is enforced. Needs Docker and a checkout of platform-db;
 * skipped if the migration files are not found.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AllocationIT {
    private static final String APP_ROLE = "platform_app";
    private static final String APP_PASSWORD = "it-app-password";

    private static PostgreSQLContainer postgres;
    /** Superuser connection: bypasses row-level security, used to seed data and to check results. */
    private static JdbcTemplate admin;

    @Autowired
    private AgentAssignmentService assignmentService;
    @Autowired
    private AllocationService allocationService;
    /** The application's own connection (platform_app). */
    @Autowired
    private JdbcTemplate app;
    @Value("${local.server.port}")
    private int port;

    @BeforeAll
    static void startDatabase() {
        Path ddl = Path.of(System.getenv().getOrDefault("PLATFORM_DB_MIGRATIONS_DIR", "../../DB/platform-db/db/migrations"))
                .resolve("ddl");
        assumeTrue(Files.isDirectory(ddl),
                "platform-db migrations not found at " + ddl.toAbsolutePath() + "; set PLATFORM_DB_MIGRATIONS_DIR");

        postgres = new PostgreSQLContainer("postgres:18-alpine");
        postgres.start();
        // Only the ddl stream: platform-db versions ddl and dml separately and the numbers overlap.
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("filesystem:" + ddl.toAbsolutePath())
                .load()
                .migrate();

        admin = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // Copy of the platform_app grants in platform-db's deploy/ops/bootstrap/roles.sql. That script
        // uses psql variables and cannot run over JDBC. Keep the two in step.
        admin.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_PASSWORD + "'");
        admin.execute("GRANT USAGE ON SCHEMA platform TO " + APP_ROLE);
        admin.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA platform TO " + APP_ROLE);
        admin.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA platform TO " + APP_ROLE);
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl());
        registry.add("spring.datasource.username", () -> APP_ROLE);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("app.security.admin.password", () -> "it-admin-password");
    }

    @Test
    void aTenantCannotSeeOrAssignAnotherTenantsRows() {
        Inbox a = inbox();
        Inbox b = inbox();
        UUID agentA = agent(a, "ONLINE", 5, 0);
        UUID conversationA = conversation(a);

        assertThat(allocationService.getQueueStatus(b.tenant, a.inbox).queueLength()).isZero();
        assertThat(allocationService.getAvailableAgents(b.tenant, a.inbox)).isEmpty();
        assertThatThrownBy(() -> assignmentService.assignConversation(b.tenant, conversationA, agentA))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(allocationService.bulkAssignConversations(b.tenant, a.inbox, 10).assignedCount()).isZero();

        assertThat(assignmentStatus(conversationA)).isEqualTo("UNASSIGNED");
        assertThat(allocationService.getQueueStatus(a.tenant, a.inbox).queueLength()).isEqualTo(1);
    }

    @Test
    void withoutTheTenantSettingNoRowIsVisible() {
        conversation(inbox());

        assertThat(admin.queryForObject("select count(*) from platform.chat_conversation", Long.class)).isPositive();
        assertThat(app.queryForObject("select count(*) from platform.chat_conversation", Long.class)).isZero();
    }

    @Test
    void concurrentAssignsOfOneConversationProduceOneAssignment() throws Exception {
        Inbox inbox = inbox();
        UUID conversation = conversation(inbox);
        List<UUID> agents = List.of(agent(inbox, "ONLINE", 5, 0), agent(inbox, "ONLINE", 5, 0),
                agent(inbox, "ONLINE", 5, 0), agent(inbox, "ONLINE", 5, 0));

        long succeeded = runConcurrently(agents.stream()
                .<Callable<Boolean>>map(agent -> () -> tryAssign(inbox.tenant, conversation, agent))
                .toList());

        assertThat(succeeded).isEqualTo(1);
        assertThat(admin.queryForObject(
                "select count(*) from platform.chat_conversation_assignment where conversation_id = ? and ended_at is null",
                Long.class, conversation)).isEqualTo(1);
        assertThat(admin.queryForObject(
                "select sum(active_count) from platform.chat_agent_profile where tenant_id = ?",
                Long.class, inbox.tenant)).isEqualTo(1);
    }

    @Test
    void concurrentAssignsNeverExceedAnAgentsCapacity() throws Exception {
        Inbox inbox = inbox();
        UUID agent = agent(inbox, "ONLINE", 2, 0);
        List<UUID> conversations = List.of(conversation(inbox), conversation(inbox), conversation(inbox),
                conversation(inbox), conversation(inbox), conversation(inbox));

        long succeeded = runConcurrently(conversations.stream()
                .<Callable<Boolean>>map(conversation -> () -> tryAssign(inbox.tenant, conversation, agent))
                .toList());

        assertThat(succeeded).isEqualTo(2);
        assertThat(activeCount(agent)).isEqualTo(2);
    }

    @Test
    void bulkAssignGivesWorkToTheLeastLoadedAgent() {
        Inbox inbox = inbox();
        UUID idle = agent(inbox, "ONLINE", 5, 0);
        UUID loaded = agent(inbox, "ONLINE", 5, 2);
        agent(inbox, "AWAY", 5, 0); // never picked automatically
        conversation(inbox);
        conversation(inbox);

        BulkAssignmentResult result = allocationService.bulkAssignConversations(inbox.tenant, inbox.inbox, 10);

        assertThat(result.assignedCount()).isEqualTo(2);
        assertThat(activeCount(idle)).isEqualTo(2);
        assertThat(activeCount(loaded)).isEqualTo(2);
    }

    @Test
    void unassignFreesCapacity() {
        Inbox inbox = inbox();
        UUID agent = agent(inbox, "ONLINE", 1, 0);
        UUID first = conversation(inbox);
        UUID second = conversation(inbox);

        assignmentService.assignConversation(inbox.tenant, first, agent);
        assertThatThrownBy(() -> assignmentService.assignConversation(inbox.tenant, second, agent))
                .isInstanceOf(AllocationException.class);

        assignmentService.unassignConversation(inbox.tenant, first, "test");

        assertThat(activeCount(agent)).isZero();
        assertThat(assignmentStatus(first)).isEqualTo("UNASSIGNED");
        assertThat(admin.queryForObject(
                "select count(*) from platform.chat_conversation_assignment where conversation_id = ? and ended_at is not null",
                Long.class, first)).isEqualTo(1);
        assertThat(assignmentService.assignConversation(inbox.tenant, second, agent).success()).isTrue();
    }

    @Test
    void theTenantHeaderDecidesWhatAnHttpCallMaySee() throws Exception {
        Inbox inbox = inbox();
        agent(inbox, "ONLINE", 5, 0);
        String path = "/allocation/available-agents?inboxId=" + inbox.inbox;

        HttpResponse<String> ok = http(path, "it-" + inbox.tenant);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).contains("\"availability\":\"ONLINE\"");

        HttpResponse<String> missing = http(path, null);
        assertThat(missing.statusCode()).isEqualTo(400);
        assertThat(missing.body()).isEqualTo("{\"error\":\"Missing X-Tenant-Key header\"}");

        HttpResponse<String> unknown = http(path, "no-such-tenant");
        assertThat(unknown.statusCode()).isEqualTo(403);
        assertThat(unknown.body()).isEqualTo("{\"error\":\"Unknown or inactive tenant\"}");

        HttpResponse<String> badId = http("/allocation/available-agents?inboxId=not-a-uuid", "it-" + inbox.tenant);
        assertThat(badId.statusCode()).isEqualTo(400);
        assertThat(badId.body()).isEqualTo("{\"error\":\"Invalid value for parameter inboxId\"}");

        HttpResponse<String> noId = http("/allocation/available-agents", "it-" + inbox.tenant);
        assertThat(noId.statusCode()).isEqualTo(400);
        assertThat(noId.body()).isEqualTo("{\"error\":\"Missing parameter inboxId\"}");
    }

    private HttpResponse<String> http(String path, String tenantKey) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (tenantKey != null) {
            request.header("X-Tenant-Key", tenantKey);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private boolean tryAssign(UUID tenant, UUID conversation, UUID agent) {
        try {
            return assignmentService.assignConversation(tenant, conversation, agent).success();
        } catch (AllocationException rejected) {
            return false;
        }
    }

    /** @return how many tasks returned true; any other exception fails the test */
    private static long runConcurrently(List<Callable<Boolean>> tasks) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(tasks.size())) {
            long succeeded = 0;
            for (Future<Boolean> future : executor.invokeAll(tasks)) {
                if (future.get()) {
                    succeeded++;
                }
            }
            return succeeded;
        }
    }

    private static int activeCount(UUID agent) {
        return admin.queryForObject("select active_count from platform.chat_agent_profile where id = ?", Integer.class, agent);
    }

    private static String assignmentStatus(UUID conversation) {
        return admin.queryForObject("select assignment_status from platform.chat_conversation where id = ?", String.class, conversation);
    }

    // Test data. Every test builds its own tenant, so tests do not see each other's rows.

    private record Inbox(UUID tenant, UUID workspace, UUID channel, UUID inbox, UUID contact) {
    }

    private static Inbox inbox() {
        Inbox i = new Inbox(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        admin.update("insert into platform.tenant (id, tenant_key, name, status, created_by, updated_by) values (?, ?, 'IT', 'ACTIVE', 'it', 'it')",
                i.tenant, "it-" + i.tenant);
        admin.update("insert into platform.chat_channel (id, tenant_id, workspace_id, name, created_by, updated_by) values (?, ?, ?, 'IT', 'it', 'it')",
                i.channel, i.tenant, i.workspace);
        admin.update("insert into platform.chat_inbox (id, tenant_id, workspace_id, channel_id, name, created_by, updated_by) values (?, ?, ?, ?, 'IT', 'it', 'it')",
                i.inbox, i.tenant, i.workspace, i.channel);
        admin.update("insert into platform.chat_contact (id, tenant_id, created_by, updated_by) values (?, ?, 'it', 'it')",
                i.contact, i.tenant);
        return i;
    }

    private static UUID agent(Inbox i, String availability, int maxActive, int activeCount) {
        UUID id = UUID.randomUUID();
        admin.update("insert into platform.chat_agent_profile (id, tenant_id, user_id, max_active, active_count, availability, created_by, updated_by) values (?, ?, ?, ?, ?, ?, 'it', 'it')",
                id, i.tenant, UUID.randomUUID(), maxActive, activeCount, availability);
        admin.update("insert into platform.chat_inbox_agent (tenant_id, inbox_id, agent_id, created_by, updated_by) values (?, ?, ?, 'it', 'it')",
                i.tenant, i.inbox, id);
        return id;
    }

    private static UUID conversation(Inbox i) {
        UUID id = UUID.randomUUID();
        admin.update("insert into platform.chat_conversation (id, tenant_id, workspace_id, channel_id, inbox_id, contact_id, created_by, updated_by) values (?, ?, ?, ?, ?, ?, 'it', 'it')",
                id, i.tenant, i.workspace, i.channel, i.inbox, i.contact);
        return id;
    }
}
