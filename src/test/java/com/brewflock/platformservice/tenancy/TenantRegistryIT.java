package com.brewflock.platformservice.tenancy;

import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The tenant registry for platform administrators, over real HTTP on platform-db's schema as platform_app. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantRegistryIT {

    private final HttpClient http = HttpClient.newHttpClient();
    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int port;

    private String platformAdmin;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void signInAdmin() {
        platformAdmin = TestIssuer.token("admin-" + UUID.randomUUID(), "platform-admin");
    }

    private record Reply(int status, Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items() {
            return (List<Map<String, Object>>) body.get("items");
        }
    }

    @Test
    void listFindsEveryTenantWithMembersAndFiltersByStatusAndText() {
        String owner = userId(TestIssuer.token("owner-" + UUID.randomUUID()));
        String word = "zq" + UUID.randomUUID().toString().substring(0, 8);
        String active = tenant(word + "-active", "Registry active", owner);
        String suspended = tenant(word + "-susp", "Registry suspended", owner);
        assertThat(call("POST", "/api/v1/tenants/" + suspended + "/suspend", platformAdmin, null).status()).isEqualTo(200);

        Reply all = call("GET", "/api/v1/tenants?q=" + word + "&size=100", platformAdmin, null);
        assertThat(all.status()).isEqualTo(200);
        assertThat(all.items()).extracting(t -> t.get("id")).containsExactlyInAnyOrder(active, suspended);
        assertThat(all.items().getFirst().get("activeMembers")).isEqualTo(1);
        assertThat(all.body().get("total")).isEqualTo(2);

        Reply onlySuspended = call("GET", "/api/v1/tenants?q=" + word + "&status=SUSPENDED", platformAdmin, null);
        assertThat(onlySuspended.items()).extracting(t -> t.get("id")).containsExactly(suspended);
        assertThat(call("GET", "/api/v1/tenants?q=" + word + "&size=1&page=1", platformAdmin, null).items()).hasSize(1);
        // A wildcard is text, not a pattern
        assertThat(call("GET", "/api/v1/tenants?q=%25", platformAdmin, null).items()).isEmpty();
        assertThat(call("GET", "/api/v1/tenants?status=NOPE", platformAdmin, null).status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/tenants?size=101", platformAdmin, null).status()).isEqualTo(400);
    }

    @Test
    void onlyPlatformAdministratorsMayUseTheRegistry() {
        String member = TestIssuer.token("member-" + UUID.randomUUID());
        String tenant = tenant("t-" + UUID.randomUUID().toString().substring(0, 20), "Closed", userId(member));
        for (String path : List.of("/api/v1/tenants", "/api/v1/tenants/" + tenant + "/audit",
                "/api/v1/tenants/" + tenant + "/memberships", "/api/v1/platform/users?q=ab")) {
            assertThat(call("GET", path, member, null).status()).as(path).isEqualTo(403);
        }
        assertThat(http.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/tenants")).build(),
                HttpResponse.BodyHandlers.ofString()).join().statusCode()).isEqualTo(401);
    }

    @Test
    void membersAndAuditOfATenantNameThePeopleAndAreRefusedForUnknownTenants() {
        String owner = userId(TestIssuer.token("owner-" + UUID.randomUUID()));
        admin.update("UPDATE platform.platform_user SET email = ?, display_name = 'Olive Owner' WHERE id = ?::uuid",
                "olive-" + UUID.randomUUID() + "@example.test", owner);
        String tenant = tenant("t-" + UUID.randomUUID().toString().substring(0, 20), "Detail", owner);

        Reply members = call("GET", "/api/v1/tenants/" + tenant + "/memberships", platformAdmin, null);
        assertThat(members.status()).isEqualTo(200);
        assertThat(members.items()).singleElement().satisfies(m -> {
            assertThat(m.get("userId")).isEqualTo(owner);
            assertThat(m.get("displayName")).isEqualTo("Olive Owner");
            assertThat(m.get("role")).isEqualTo("OWNER");
        });

        Reply audit = call("GET", "/api/v1/tenants/" + tenant + "/audit", platformAdmin, null);
        assertThat(audit.status()).isEqualTo(200);
        assertThat(audit.items()).extracting(e -> e.get("action")).contains("tenant.created", "tenant.activated");
        assertThat(audit.items().getFirst()).doesNotContainKey("details");

        String unknown = UUID.randomUUID().toString();
        assertThat(call("GET", "/api/v1/tenants/" + unknown + "/audit", platformAdmin, null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/tenants/" + unknown + "/memberships", platformAdmin, null).status()).isEqualTo(404);
    }

    @Test
    void userSearchMatchesTheStartOfAnEmailAndNothingElse() {
        String id = userId(TestIssuer.token("search-" + UUID.randomUUID()));
        String prefix = "find" + UUID.randomUUID().toString().substring(0, 8);
        admin.update("UPDATE platform.platform_user SET email = ?, display_name = 'Sam Search' WHERE id = ?::uuid",
                prefix + "@Example.test", id);

        Reply hit = call("GET", "/api/v1/platform/users?q=" + prefix.toUpperCase(), platformAdmin, null);
        assertThat(hit.status()).isEqualTo(200);
        assertThat(hit.items()).singleElement().satisfies(u -> {
            assertThat(u.get("id")).isEqualTo(id);
            assertThat(u.get("displayName")).isEqualTo("Sam Search");
        });
        assertThat(call("GET", "/api/v1/platform/users?q=" + prefix.substring(2), platformAdmin, null).items()).isEmpty();
        assertThat(call("GET", "/api/v1/platform/users?q=a", platformAdmin, null).status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/platform/users?q=%25%25", platformAdmin, null).items()).isEmpty();
    }

    @Test
    void theRegistrySettingIsNotLeftOnAPooledConnection() {
        tenant("t-" + UUID.randomUUID().toString().substring(0, 20), "Leak check", userId(TestIssuer.token("o-" + UUID.randomUUID())));
        for (int i = 0; i < 20; i++) {
            call("GET", "/api/v1/tenants", platformAdmin, null);
        }
        // An ordinary user's own listing still sees only their own tenants, never the registry
        String stranger = TestIssuer.token("stranger-" + UUID.randomUUID());
        for (int i = 0; i < 20; i++) {
            assertThat(call("GET", "/api/v1/me/tenants", stranger, null).items()).isEmpty();
        }
    }

    private String userId(String token) {
        return String.valueOf(call("GET", "/api/v1/me", token, null).body().get("userId"));
    }

    private String tenant(String key, String name, String ownerUserId) {
        String body = "{\"tenantKey\":\"" + key + "\",\"name\":\"" + name + "\",\"ownerUserId\":\"" + ownerUserId + "\"}";
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/tenants"))
                .header("Authorization", "Bearer " + platformAdmin).header("Content-Type", "application/json")
                .header("Idempotency-Key", "key-" + UUID.randomUUID()).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        Reply reply = send(request);
        assertThat(reply.status()).isEqualTo(201);
        return String.valueOf(reply.body().get("id"));
    }

    private Reply call(String method, String path, String token, String body) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return send(request.build());
    }

    private Reply send(HttpRequest request) {
        HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        Map<String, Object> body = text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of();
        return new Reply(response.statusCode(), body);
    }
}
