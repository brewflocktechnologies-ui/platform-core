package com.brewflock.platformservice.feature;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.ApiClient.Reply;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import com.brewflock.platformservice.UnleashServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Entitlements, rollout and support modes over real HTTP, on the real schema and a real Unleash. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FeatureIT {

    private static final String HUMAN = "capability.human-chat";
    private static final String AI = "capability.ai-chat";

    private final JdbcTemplate admin = PlatformDatabase.start().admin();
    private final UnleashServer unleash = UnleashServer.start();

    @LocalServerPort
    private int port;

    private ApiClient api;
    private Person platformAdmin;
    private Person owner;
    private String tenant;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestIssuer.register(registry);
        UnleashServer server = UnleashServer.start();
        String backup = Files.createTempFile("flags", ".json").toString();
        Files.delete(java.nio.file.Path.of(backup));
        registry.add("app.flags.unleash-url", server::url);
        registry.add("app.flags.unleash-token", () -> UnleashServer.CLIENT_TOKEN);
        registry.add("app.flags.refresh-seconds", () -> "1");
        registry.add("app.flags.backup-file", () -> backup);
    }

    @BeforeEach
    void aTenant() {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
        unleash.set(HUMAN, true);
        unleash.set(AI, false);
        await(() -> !rolledOut(tenant, owner, "AI_CHAT") && rolledOut(tenant, owner, "HUMAN_CHAT"));
    }

    @Test
    void aRolloutSwitchCanNeverGiveWhatWasNotBought() {
        assertThat(capability(tenant, owner, "HUMAN_CHAT").string("allowed")).isEqualTo("true");
        assertThat(capability(tenant, owner, "AI_CHAT").string("allowed")).isEqualTo("false");

        unleash.set(AI, true);
        await(() -> rolledOut(tenant, owner, "AI_CHAT"));

        // Starter: switched on, still not allowed
        Reply starter = capability(tenant, owner, "AI_CHAT");
        assertThat(starter.string("entitled")).isEqualTo("false");
        assertThat(starter.string("allowed")).isEqualTo("false");

        plan("PROFESSIONAL", "ACTIVE");
        assertThat(capability(tenant, owner, "AI_CHAT").string("allowed")).isEqualTo("true");

        unleash.set(AI, false);
        await(() -> !rolledOut(tenant, owner, "AI_CHAT"));
        assertThat(capability(tenant, owner, "AI_CHAT").string("allowed")).isEqualTo("false");
        assertThat(capability(tenant, owner, "NOT_A_CAPABILITY").string("allowed")).isEqualTo("false");
    }

    @Test
    void anOutageKeepsTheLastStateAndChangesArriveAfterRecovery() throws InterruptedException {
        plan("PROFESSIONAL", "ACTIVE");
        unleash.set(AI, true);
        await(() -> rolledOut(tenant, owner, "AI_CHAT"));

        unleash.pause();
        try {
            Thread.sleep(3000);
            assertThat(capability(tenant, owner, "AI_CHAT").string("allowed")).isEqualTo("true");
            assertThat(capability(tenant, owner, "HUMAN_CHAT").string("allowed")).isEqualTo("true");
        } finally {
            unleash.resume();
        }
        unleash.set(AI, false);
        await(() -> !rolledOut(tenant, owner, "AI_CHAT"));
    }

    @Test
    void aFlagCanTargetOneTenantByTheContextTheApplicationSends() {
        Person second = api.person();
        String other = api.tenantOwnedBy(platformAdmin, second);
        try {
            unleash.onlyFor(AI, tenant);
            await(() -> rolledOut(tenant, owner, "AI_CHAT"));
            assertThat(rolledOut(other, second, "AI_CHAT")).isFalse();
        } finally {
            unleash.removeStrategies(AI);
        }
        assertThat(api.call("GET", "/api/v1/me/capabilities", owner, tenant, null).text())
                .contains("\"plan\":\"STARTER\"", "\"capability\":\"HUMAN_CHAT\"");
    }

    @Test
    void aFailedEntitlementLookupGrantsNothing() {
        admin.execute("REVOKE SELECT ON platform.plan_capability FROM platform_app_rw");
        try {
            Reply reply = capability(tenant, owner, "HUMAN_CHAT");
            assertThat(reply.status()).isEqualTo(500);
            assertThat(reply.text()).doesNotContain("\"allowed\":true");
        } finally {
            admin.execute("GRANT SELECT ON platform.plan_capability TO platform_app_rw");
        }
    }

    @Test
    void eachPlanAndSubscriptionStateGrantsExactlyItsCapabilities() {
        // Never subscribed: Starter
        assertThat(entitlements()).contains("\"plan\":\"STARTER\"", "\"capabilities\":[\"HUMAN_CHAT\"]");
        plan("PROFESSIONAL", "TRIAL");
        assertThat(entitlements()).contains("\"capabilities\":[\"AI_CHAT\",\"AI_HANDOFF\",\"DESIGN_STUDIO\",\"HUMAN_CHAT\"]");
        plan("ENTERPRISE", "PAST_DUE");
        assertThat(entitlements()).contains("\"current\":true",
                "\"capabilities\":[\"AI_CHAT\",\"AI_HANDOFF\",\"AUDIT_EXPORT\",\"DESIGN_STUDIO\",\"HUMAN_CHAT\",\"SAML\"]");
        plan("ENTERPRISE", "CANCELLED");
        assertThat(entitlements()).contains("\"current\":false", "\"capabilities\":[]");
        assertThat(capability(tenant, owner, "HUMAN_CHAT").string("allowed")).isEqualTo("false");
        plan("STARTER", "ACTIVE");
        assertThat(entitlements()).contains("\"capabilities\":[\"HUMAN_CHAT\"]");
        plan("STARTER", "EXPIRED");
        assertThat(entitlements()).contains("\"capabilities\":[]");

        // A subscription that has run out grants nothing whatever its status says
        plan("PROFESSIONAL", "ACTIVE");
        admin.update("UPDATE platform.subscription SET ends_at = now() - interval '1 day' "
                + "WHERE tenant_id = ?::uuid AND status = 'ACTIVE'", tenant);
        assertThat(entitlements()).contains("\"current\":false", "\"capabilities\":[]");
        assertThat(count("SELECT count(*) FROM platform.subscription WHERE tenant_id = ?::uuid "
                + "AND status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')")).isEqualTo(1);
        // Setting the plan again renews it
        plan("PROFESSIONAL", "ACTIVE");
        assertThat(entitlements()).contains("\"current\":true");
    }

    @Test
    void anOverrideAddsOrRemovesOneCapability() {
        override("SAML", true);
        override("HUMAN_CHAT", false);

        assertThat(entitlements()).contains("\"capabilities\":[\"SAML\"]");

        plan("STARTER", "CANCELLED");
        assertThat(entitlements()).contains("\"capabilities\":[]");
    }

    @Test
    void onlyMembersReadAndOnlyPlatformAdministratorsSetAPlan() {
        Person stranger = api.person();
        String other = api.tenantOwnedBy(platformAdmin, stranger);
        String base = "/api/v1/tenants/" + tenant;

        for (String path : List.of("/entitlements", "/capabilities/HUMAN_CHAT", "/support-settings")) {
            assertThat(api.call("GET", base + path, stranger, null, null).status()).as(path).isEqualTo(403);
            // A platform administrator is not a member
            assertThat(api.call("GET", base + path, platformAdmin, null, null).status()).as(path).isEqualTo(403);
        }
        for (Person outsider : List.of(stranger, platformAdmin)) {
            assertThat(api.call("PATCH", base + "/support-settings", outsider, null, "{\"mode\":\"HUMAN_ONLY\"}")
                    .status()).isEqualTo(403);
        }
        assertThat(api.call("GET", "/api/v1/me/capabilities", owner, other, null).status()).isEqualTo(403);
        assertThat(api.call("GET", "/api/v1/me/capabilities", owner, null, null).status()).isEqualTo(400);
        assertThat(api.call("GET", base + "/subscription", owner, null, null).status()).isEqualTo(403);
        assertThat(api.call("PUT", base + "/subscription", owner, null,
                "{\"plan\":\"ENTERPRISE\",\"status\":\"ACTIVE\"}").status()).isEqualTo(403);
        assertThat(api.call("PUT", base + "/subscription", platformAdmin, null, "{\"plan\":\"GOLD\"}").status())
                .isEqualTo(400);
        assertThat(api.call("GET", "/api/v1/tenants/" + java.util.UUID.randomUUID() + "/subscription", platformAdmin,
                null, null).status()).isEqualTo(404);
    }

    @Test
    void aSupportModeNeedsWhatThePlanIncludes() {
        String path = "/api/v1/tenants/" + tenant + "/support-settings";

        assertThat(api.call("GET", path, owner, null, null).string("mode")).isEqualTo("HUMAN_ONLY");
        Reply refused = support(owner, "AI_FIRST");
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.string("detail")).contains("AI_CHAT", "AI_HANDOFF");
        assertThat(support(owner, "AI_ONLY").status()).isEqualTo(422);

        plan("PROFESSIONAL", "ACTIVE");
        assertThat(support(owner, "AI_ONLY").status()).isEqualTo(200);
        assertThat(support(owner, "AI_FIRST").string("usable")).isEqualTo("true");
        assertThat(support(owner, "AI_FIRST").status()).isEqualTo(200);

        Person member = api.person();
        api.call("POST", "/api/v1/memberships", owner, tenant,
                "{\"userId\":\"" + member.userId() + "\",\"role\":\"MEMBER\"}");
        assertThat(api.call("GET", path, member, null, null).status()).isEqualTo(200);
        assertThat(support(member, "HUMAN_ONLY").status()).isEqualTo(403);

        plan("STARTER", "ACTIVE");
        Reply downgraded = api.call("GET", path, owner, null, null);
        assertThat(downgraded.string("mode")).isEqualTo("AI_FIRST");
        assertThat(downgraded.string("usable")).isEqualTo("false");
        assertThat(support(owner, "HUMAN_ONLY").status()).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM platform.tenant_audit_event WHERE tenant_id = ?::uuid "
                + "AND action = 'support_settings.changed'")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM platform.tenant_audit_event WHERE tenant_id = ?::uuid "
                + "AND action = 'subscription.changed' AND details ->> 'value' = 'PROFESSIONAL ACTIVE'")).isEqualTo(1);
    }

    @Test
    void concurrentPlanChangesLeaveOneRunningSubscription() {
        var calls = IntStream.range(0, 8).mapToObj(i -> CompletableFuture.supplyAsync(() -> api.call("PUT",
                "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"" + (i % 2 == 0 ? "PROFESSIONAL" : "ENTERPRISE") + "\",\"status\":\"ACTIVE\"}")))
                .toList();

        assertThat(calls.stream().map(c -> c.join().status())).containsOnly(200);
        assertThat(count("SELECT count(*) FROM platform.subscription WHERE tenant_id = ?::uuid")).isEqualTo(1);
    }

    // ---- helpers ----

    private void plan(String plan, String status) {
        Reply reply = api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"" + plan + "\",\"status\":\"" + status + "\"}");
        assertThat(reply.status()).isEqualTo(200);
    }

    private String entitlements() {
        return api.call("GET", "/api/v1/tenants/" + tenant + "/entitlements", owner, null, null).text();
    }

    private Reply capability(String tenantId, Person as, String code) {
        return api.call("GET", "/api/v1/tenants/" + tenantId + "/capabilities/" + code, as, null, null);
    }

    private boolean rolledOut(String tenantId, Person as, String code) {
        return "true".equals(capability(tenantId, as, code).string("rolledOut"));
    }

    private Reply support(Person as, String mode) {
        return api.call("PATCH", "/api/v1/tenants/" + tenant + "/support-settings", as, null,
                "{\"mode\":\"" + mode + "\"}");
    }

    private void override(String capability, boolean enabled) {
        admin.update("INSERT INTO platform.tenant_capability_override (tenant_id, capability_id, enabled, reason) "
                + "SELECT ?::uuid, id, ?, 'test' FROM platform.capability WHERE code = ?", tenant, enabled, capability);
    }

    private int count(String sql) {
        return admin.queryForObject(sql, Integer.class, tenant);
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (!condition.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as("flag change did not arrive").isLessThan(deadline);
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
