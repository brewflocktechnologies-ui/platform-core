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

/** What a tenant's owner does with the team: see who they are, find a person by e-mail, add, re-role, remove. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantTeamIT {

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

    private record Person(String token, String id, String email) {
    }

    private record Reply(int status, Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items() {
            return (List<Map<String, Object>>) body.get("items");
        }
    }

    private Person person(String name) {
        String token = TestIssuer.token("p-" + UUID.randomUUID());
        String id = String.valueOf(call("GET", "/api/v1/me", token, null, null).body().get("userId"));
        String email = name.toLowerCase().replace(' ', '.') + "." + UUID.randomUUID().toString().substring(0, 8) + "@Example.test";
        admin.update("UPDATE platform.platform_user SET email = ?, display_name = ? WHERE id = ?::uuid", email, name, id);
        return new Person(token, id, email);
    }

    private String tenant(Person owner) {
        String body = "{\"tenantKey\":\"t-" + UUID.randomUUID().toString().substring(0, 20) + "\",\"name\":\"Team\",\"ownerUserId\":\"" + owner.id() + "\"}";
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/tenants"))
                .header("Authorization", "Bearer " + platformAdmin).header("Content-Type", "application/json")
                .header("Idempotency-Key", "key-" + UUID.randomUUID()).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        Reply reply = send(request);
        assertThat(reply.status()).isEqualTo(201);
        return String.valueOf(reply.body().get("id"));
    }

    @Test
    void theOwnerSeesWhoTheMembersAreAndAddsRenamesAndRemovesOne() {
        Person owner = person("Olive Owner");
        Person newcomer = person("Nina Newcomer");
        String tenant = tenant(owner);

        Reply members = call("GET", "/api/v1/memberships", owner.token(), tenant, null);
        assertThat(members.status()).isEqualTo(200);
        assertThat(members.items()).singleElement().satisfies(m -> {
            assertThat(m.get("displayName")).isEqualTo("Olive Owner");
            assertThat(m.get("email")).isEqualTo(owner.email());
            assertThat(m.get("role")).isEqualTo("OWNER");
        });

        // Found by the whole address, whatever its case; the id is what is then added
        Reply found = call("GET", "/api/v1/memberships/lookup?email=" + newcomer.email().toUpperCase(), owner.token(), tenant, null);
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body()).containsEntry("id", newcomer.id()).containsEntry("displayName", "Nina Newcomer");
        Reply added = call("POST", "/api/v1/memberships", owner.token(), tenant, "{\"userId\":\"" + newcomer.id() + "\",\"role\":\"MEMBER\"}");
        assertThat(added.status()).isEqualTo(200);
        String membership = String.valueOf(added.body().get("id"));

        Reply promoted = call("PATCH", "/api/v1/memberships/" + membership, owner.token(), tenant, "{\"role\":\"ADMIN\"}");
        assertThat(promoted.body()).containsEntry("role", "ADMIN");
        assertThat(call("GET", "/api/v1/memberships", owner.token(), tenant, null).items()).extracting(m -> m.get("displayName"))
                .containsExactlyInAnyOrder("Olive Owner", "Nina Newcomer");

        assertThat(call("DELETE", "/api/v1/memberships/" + membership, owner.token(), tenant, null).status()).isEqualTo(200);
        // The last owner cannot go
        String ownerMembership = String.valueOf(call("GET", "/api/v1/memberships", owner.token(), tenant, null).items().stream()
                .filter(m -> "OWNER".equals(m.get("role"))).findFirst().orElseThrow().get("id"));
        assertThat(call("DELETE", "/api/v1/memberships/" + ownerMembership, owner.token(), tenant, null).status()).isEqualTo(409);
    }

    @Test
    void theLookupFindsOnlyAWholeAddressAndOnlyForThoseWhoManageMembers() {
        Person owner = person("Olive Owner");
        Person member = person("Mia Member");
        Person target = person("Tess Target");
        String tenant = tenant(owner);
        call("POST", "/api/v1/memberships", owner.token(), tenant, "{\"userId\":\"" + member.id() + "\",\"role\":\"MEMBER\"}");

        String partial = target.email().substring(0, target.email().indexOf('@'));
        assertThat(call("GET", "/api/v1/memberships/lookup?email=" + partial, owner.token(), tenant, null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/memberships/lookup?email=%25", owner.token(), tenant, null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/memberships/lookup?email=nobody@example.test", owner.token(), tenant, null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/memberships/lookup?email=", owner.token(), tenant, null).status()).isEqualTo(400);
        // A plain member and an outsider may not ask
        assertThat(call("GET", "/api/v1/memberships/lookup?email=" + target.email(), member.token(), tenant, null).status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/memberships/lookup?email=" + target.email(), target.token(), tenant, null).status()).isEqualTo(403);
        // A suspended user is not found
        admin.update("UPDATE platform.platform_user SET status = 'SUSPENDED' WHERE id = ?::uuid", target.id());
        assertThat(call("GET", "/api/v1/memberships/lookup?email=" + target.email(), owner.token(), tenant, null).status()).isEqualTo(404);
    }

    @Test
    void organizationMembersCarryNamesToo() {
        Person owner = person("Olive Owner");
        Person colleague = person("Cal Colleague");
        String tenant = tenant(owner);
        call("POST", "/api/v1/memberships", owner.token(), tenant, "{\"userId\":\"" + colleague.id() + "\",\"role\":\"MEMBER\"}");
        var create = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/organizations"))
                .header("Authorization", "Bearer " + owner.token()).header("X-Tenant-ID", tenant).header("Content-Type", "application/json")
                .header("Idempotency-Key", "org-" + UUID.randomUUID()).POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Sales\"}")).build();
        String organization = String.valueOf(send(create).body().get("id"));
        call("POST", "/api/v1/organizations/" + organization + "/memberships", owner.token(), tenant,
                "{\"userId\":\"" + colleague.id() + "\",\"role\":\"MEMBER\"}");

        Reply members = call("GET", "/api/v1/organizations/" + organization + "/memberships", owner.token(), tenant, null);

        assertThat(members.status()).isEqualTo(200);
        assertThat(members.items()).singleElement().satisfies(m -> {
            assertThat(m.get("displayName")).isEqualTo("Cal Colleague");
            assertThat(m.get("email")).isEqualTo(colleague.email());
        });
    }

    private Reply call(String method, String path, String token, String tenant, String body) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (tenant != null) {
            request.header("X-Tenant-ID", tenant);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return send(request.build());
    }

    private Reply send(HttpRequest request) {
        HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        Map<String, Object> body = text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of();
        return new Reply(response.statusCode(), body);
    }
}
