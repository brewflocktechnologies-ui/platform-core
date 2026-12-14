package com.brewflock.platformservice.tenancy;

import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** The tenancy API over real HTTP, on platform-db's schema as the least-privilege role. No mocks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenancyIT {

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

    private record Person(String token, String userId) {
    }

    private record Reply(int status, Map<String, Object> body, String text, String contentType) {
        String string(String field) {
            return String.valueOf(body.get(field));
        }
    }

    // ---- provisioning ----

    @Test
    void provisioningIsIdempotentAndRefusesWhatItShould() {
        Person owner = person();
        String key = "key-" + UUID.randomUUID();
        String body = create(tenantKey(), "Acme", owner);

        Reply first = provision(platformAdmin, key, body);
        Reply replay = provision(platformAdmin, key, body);

        assertThat(first.status()).isEqualTo(201);
        assertThat(first.string("status")).isEqualTo("ACTIVE");
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.string("id")).isEqualTo(first.string("id"));
        assertThat(provision(platformAdmin, key, create(tenantKey(), "Other", owner)).status()).isEqualTo(422);
        assertThat(provision(platformAdmin, "key-" + UUID.randomUUID(), create(first.string("tenantKey"), "x", owner))
                .status()).isEqualTo(409);
        assertThat(provision(platformAdmin, "key-" + UUID.randomUUID(),
                "{\"tenantKey\":\"" + tenantKey() + "\",\"name\":\"x\",\"ownerUserId\":\"" + UUID.randomUUID() + "\"}")
                .status()).isEqualTo(422);
        assertThat(provision(owner.token(), "key-" + UUID.randomUUID(), body).status()).isEqualTo(403);
        assertThat(provision(platformAdmin, "key-" + UUID.randomUUID(), create("Bad Key", "x", owner)).status())
                .isEqualTo(400);
        assertThat(provision(platformAdmin, null, body).status()).isEqualTo(400);
        assertThat(count("SELECT count(*) FROM platform.tenant_membership WHERE tenant_id = ?::uuid", first.string("id")))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM platform.tenant_settings WHERE tenant_id = ?::uuid", first.string("id")))
                .isEqualTo(1);
    }

    @Test
    void concurrentProvisioningWithOneKeyCreatesOneTenant() {
        Person owner = person();
        String tenantKey = tenantKey();
        String key = "key-" + UUID.randomUUID();
        String body = create(tenantKey, "Race", owner);

        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            calls.add(http.sendAsync(request("POST", "/api/v1/tenants", platformAdmin, null, key, body),
                    HttpResponse.BodyHandlers.ofString()));
        }
        List<HttpResponse<String>> replies = calls.stream().map(CompletableFuture::join).toList();

        assertThat(replies).extracting(HttpResponse::statusCode).containsOnly(200, 201).containsOnlyOnce(201);
        assertThat(count("SELECT count(*) FROM platform.tenant WHERE tenant_key = ?", tenantKey)).isEqualTo(1);
    }

    // ---- selection and isolation ----

    @Test
    void oneUserInTwoTenantsSeesExactlyThoseAndOnlyTheSelectedOne() {
        Person person = person();
        Person stranger = person();
        String a = tenant(person);
        String b = tenant(person);
        tenant(stranger);

        Reply mine = call("GET", "/api/v1/me/tenants", person.token(), null, null);

        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.text()).contains(a, b).contains("\"total\":2");
        assertThat(call("GET", "/api/v1/tenant", person.token(), a, null).string("id")).isEqualTo(a);
        assertThat(call("GET", "/api/v1/tenant", person.token(), b, null).string("id")).isEqualTo(b);
    }

    @Test
    void anOutsiderAndAnUnknownTenantGetTheSameAnswer() {
        String a = tenant(person());
        Person stranger = person();

        Reply outsider = call("GET", "/api/v1/tenant", stranger.token(), a, null);
        Reply unknown = call("GET", "/api/v1/tenant", stranger.token(), UUID.randomUUID().toString(), null);

        assertThat(outsider.status()).isEqualTo(403);
        assertThat(outsider.contentType()).startsWith("application/problem+json");
        assertThat(unknown.status()).isEqualTo(403);
        assertThat(unknown.string("detail")).isEqualTo(outsider.string("detail")).isEqualTo("Access denied");
        assertThat(call("GET", "/api/v1/tenant", stranger.token(), null, null).status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/tenant", stranger.token(), "not-a-uuid", null).status()).isEqualTo(400);
        assertThat(call("GET", "/api/v1/tenants/" + a, stranger.token(), null, null).status()).isEqualTo(403);
    }

    @Test
    void anOwnerCannotReachAnotherTenantsMembership() {
        Person ownerA = person();
        Person ownerB = person();
        String a = tenant(ownerA);
        String b = tenant(ownerB);
        String membershipOfB = membershipOf(b, ownerB);

        assertThat(call("DELETE", "/api/v1/memberships/" + membershipOfB, ownerA.token(), a, null).status())
                .isEqualTo(404);
        assertThat(call("GET", "/api/v1/memberships", ownerA.token(), b, null).status()).isEqualTo(403);
    }

    // ---- membership rules ----

    @Test
    void rolesDecideWhatAMemberMayDoAndTheLastOwnerStays() {
        Person owner = person();
        Person colleague = person();
        Person third = person();
        String a = tenant(owner);

        Reply added = call("POST", "/api/v1/memberships", owner.token(), a, member(colleague, "MEMBER"));
        assertThat(added.status()).isEqualTo(200);
        String membership = added.string("id");
        assertThat(call("GET", "/api/v1/tenant", colleague.token(), a, null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/memberships", colleague.token(), a, null).status()).isEqualTo(403);

        assertThat(call("PATCH", "/api/v1/memberships/" + membership, owner.token(), a, "{\"role\":\"ADMIN\"}")
                .string("role")).isEqualTo("ADMIN");
        assertThat(call("GET", "/api/v1/memberships", colleague.token(), a, null).status()).isEqualTo(200);
        // An admin manages members, not owners
        assertThat(call("POST", "/api/v1/memberships", colleague.token(), a, member(third, "OWNER")).status())
                .isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/memberships/" + membershipOf(a, owner), colleague.token(), a, null).status())
                .isEqualTo(403);
        assertThat(call("PATCH", "/api/v1/tenant", colleague.token(), a, "{\"name\":\"x\"}").status()).isEqualTo(403);
        assertThat(call("PATCH", "/api/v1/memberships/" + membership, colleague.token(), a, "{\"role\":\"OWNER\"}")
                .status()).isEqualTo(403);
        assertThat(call("PATCH", "/api/v1/memberships/" + membershipOf(a, owner), colleague.token(), a,
                "{\"role\":\"MEMBER\"}").status()).isEqualTo(403);
        String former = call("POST", "/api/v1/memberships", owner.token(), a, member(third, "OWNER")).string("id");
        assertThat(call("DELETE", "/api/v1/memberships/" + former, owner.token(), a, null).status()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/memberships", colleague.token(), a, member(third, "MEMBER")).status())
                .isEqualTo(403);

        String ownership = membershipOf(a, owner);
        Reply demote = call("PATCH", "/api/v1/memberships/" + ownership, owner.token(), a, "{\"role\":\"ADMIN\"}");
        assertThat(demote.status()).isEqualTo(409);
        assertThat(demote.string("detail")).isEqualTo("A tenant keeps at least one owner");
        assertThat(call("DELETE", "/api/v1/memberships/" + ownership, owner.token(), a, null).status()).isEqualTo(409);
    }

    @Test
    void revocationTakesEffectOnTheNextRequestAndAMemberCanBeBroughtBack() {
        Person owner = person();
        Person colleague = person();
        String a = tenant(owner);
        String b = tenant(colleague);
        String membership = call("POST", "/api/v1/memberships", owner.token(), a, member(colleague, "MEMBER")).string("id");
        assertThat(call("GET", "/api/v1/tenant", colleague.token(), a, null).status()).isEqualTo(200);

        Reply revoked = call("DELETE", "/api/v1/memberships/" + membership, owner.token(), a, null);

        assertThat(revoked.string("status")).isEqualTo("REVOKED");
        assertThat(call("GET", "/api/v1/tenant", colleague.token(), a, null).status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/tenant", colleague.token(), b, null).status()).isEqualTo(200);
        Reply back = call("POST", "/api/v1/memberships", owner.token(), a, member(colleague, "MEMBER"));
        assertThat(back.string("id")).isEqualTo(membership);
        assertThat(back.string("status")).isEqualTo("ACTIVE");
        assertThat(call("GET", "/api/v1/tenant", colleague.token(), a, null).status()).isEqualTo(200);
    }

    @Test
    void twoOwnersRemovingEachOtherAtOnceLeaveOne() {
        for (int round = 0; round < 5; round++) {
            Person one = person();
            Person two = person();
            String a = tenant(one);
            String second = call("POST", "/api/v1/memberships", one.token(), a, member(two, "OWNER")).string("id");
            String first = membershipOf(a, one);

            var x = http.sendAsync(request("DELETE", "/api/v1/memberships/" + second, one.token(), a, null, null),
                    HttpResponse.BodyHandlers.ofString());
            var y = http.sendAsync(request("DELETE", "/api/v1/memberships/" + first, two.token(), a, null, null),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(List.of(x.join().statusCode(), y.join().statusCode())).containsOnlyOnce(200).containsAnyOf(403, 409);
            assertThat(count("SELECT count(*) FROM platform.tenant_membership "
                    + "WHERE tenant_id = ?::uuid AND role_code = 'TENANT_OWNER' AND status = 'ACTIVE'", a)).isEqualTo(1);
        }
    }

    @Test
    void aDisabledOwnerDoesNotCountAsTheRemainingOne() {
        Person owner = person();
        Person disabled = person();
        String a = tenant(owner);
        call("POST", "/api/v1/memberships", owner.token(), a, member(disabled, "OWNER"));
        admin.update("UPDATE platform.platform_user SET status = 'SUSPENDED' WHERE id = ?::uuid", disabled.userId());

        assertThat(call("DELETE", "/api/v1/memberships/" + membershipOf(a, owner), owner.token(), a, null).status())
                .isEqualTo(409);
        assertThat(call("DELETE", "/api/v1/memberships/" + membershipOf(a, disabled), owner.token(), a, null).status())
                .isEqualTo(200);
    }

    // ---- lifecycle and records ----

    @Test
    void suspensionStopsMembersAtOnceAndEveryChangeIsAudited() {
        Person owner = person();
        String a = tenant(owner);

        assertThat(call("POST", "/api/v1/tenants/" + a + "/suspend", platformAdmin, null, null).string("status"))
                .isEqualTo("SUSPENDED");
        assertThat(call("POST", "/api/v1/tenants/" + a + "/suspend", platformAdmin, null, null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/tenant", owner.token(), a, null).status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/me/tenants", owner.token(), null, null).text()).contains("SUSPENDED");
        assertThat(call("GET", "/api/v1/tenants/" + a, platformAdmin, null, null).status()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/tenants/" + a + "/activate", platformAdmin, null, null).string("status"))
                .isEqualTo("ACTIVE");
        assertThat(call("PATCH", "/api/v1/tenants/" + a, platformAdmin, null, "{\"name\":\"Renamed\"}").string("name"))
                .isEqualTo("Renamed");
        assertThat(call("GET", "/api/v1/tenant", owner.token(), a, null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/tenants/" + UUID.randomUUID(), platformAdmin, null, null).status())
                .isEqualTo(404);

        List<String> actions = admin.queryForList("SELECT action FROM platform.tenant_audit_event "
                + "WHERE tenant_id = ?::uuid ORDER BY created_at, action", String.class, a);
        assertThat(actions).containsExactlyInAnyOrder("tenant.created", "membership.added", "tenant.activated",
                "tenant.suspended", "tenant.activated", "tenant.updated");
        assertThat(count("SELECT count(*) FROM platform.tenant_outbox WHERE tenant_id = ?::uuid", a)).isEqualTo(6);
        assertThat(count("SELECT security_version FROM platform.tenant WHERE id = ?::uuid", a)).isEqualTo(3);
    }

    // ---- contract ----

    @Test
    void theApiMatchesItsContract() throws IOException {
        Map<String, Object> contract = new Yaml().load(Files.readString(Path.of("docs/openapi.yaml")));
        String served = http.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs"))
                .build(), HttpResponse.BodyHandlers.ofString()).join().body();

        assertThat(operations(JsonParserFactory.getJsonParser().parseMap(served))).isEqualTo(operations(contract));
    }

    private static TreeSet<String> operations(Map<String, Object> spec) {
        var operations = new TreeSet<String>();
        ((Map<?, ?>) spec.get("paths")).forEach((path, methods) -> ((Map<?, ?>) methods).forEach((method, operation) -> {
            var parameters = new TreeSet<String>();
            if (((Map<?, ?>) operation).get("parameters") instanceof List<?> list) {
                list.forEach(p -> parameters.add(String.valueOf(((Map<?, ?>) p).get("name"))));
            }
            operations.add(method.toString().toUpperCase() + " " + path + " " + parameters + " "
                    + requestFields(spec, (Map<?, ?>) operation) + " -> " + responseFields(spec, (Map<?, ?>) operation));
        }));
        return operations;
    }

    // The field names of the request body and of the success response, written inline or referenced
    private static TreeSet<String> requestFields(Map<String, Object> spec, Map<?, ?> operation) {
        return fields(spec, operation.get("requestBody"));
    }

    private static TreeSet<String> responseFields(Map<String, Object> spec, Map<?, ?> operation) {
        Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
        // YAML and JSON both key them as text; the served spec documents a created resource as 200
        Object success = responses.get("200") != null ? responses.get("200") : responses.get("201");
        return fields(spec, success);
    }

    private static TreeSet<String> fields(Map<String, Object> spec, Object bodyOrResponse) {
        var fields = new TreeSet<String>();
        if (!(bodyOrResponse instanceof Map<?, ?> holder) || !(holder.get("content") instanceof Map<?, ?> content)) {
            return fields;
        }
        Map<?, ?> schema = (Map<?, ?>) ((Map<?, ?>) content.values().iterator().next()).get("schema");
        if (schema.get("$ref") instanceof String ref) {
            Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) spec.get("components")).get("schemas");
            schema = (Map<?, ?>) schemas.get(ref.substring(ref.lastIndexOf('/') + 1));
            assertThat(schema).as("unresolved %s", ref).isNotNull();
        }
        if (schema.get("properties") instanceof Map<?, ?> properties) {
            properties.keySet().forEach(k -> fields.add(k.toString()));
        }
        return fields;
    }

    // ---- helpers ----

    private Person person() {
        String token = TestIssuer.token("person-" + UUID.randomUUID());
        return new Person(token, call("GET", "/api/v1/me", token, null, null).string("userId"));
    }

    private String tenant(Person owner) {
        Reply reply = provision(platformAdmin, "key-" + UUID.randomUUID(), create(tenantKey(), "Tenant", owner));
        assertThat(reply.status()).isEqualTo(201);
        return reply.string("id");
    }

    private static String tenantKey() {
        return "t-" + UUID.randomUUID().toString().substring(0, 20);
    }

    private static String create(String tenantKey, String name, Person owner) {
        return "{\"tenantKey\":\"" + tenantKey + "\",\"name\":\"" + name + "\",\"ownerUserId\":\"" + owner.userId() + "\"}";
    }

    private static String member(Person person, String role) {
        return "{\"userId\":\"" + person.userId() + "\",\"role\":\"" + role + "\"}";
    }

    private String membershipOf(String tenantId, Person person) {
        return admin.queryForObject("SELECT id::text FROM platform.tenant_membership "
                + "WHERE tenant_id = ?::uuid AND user_id = ?::uuid", String.class, tenantId, person.userId());
    }

    private int count(String sql, String argument) {
        return admin.queryForObject(sql, Integer.class, argument);
    }

    private Reply provision(String token, String idempotencyKey, String body) {
        return send(request("POST", "/api/v1/tenants", token, null, idempotencyKey, body));
    }

    private Reply call(String method, String path, String token, String tenantId, String body) {
        return send(request(method, path, token, tenantId, null, body));
    }

    private HttpRequest request(String method, String path, String token, String tenantId, String idempotencyKey,
                                String body) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (tenantId != null) {
            request.header("X-Tenant-ID", tenantId);
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return request.build();
    }

    private Reply send(HttpRequest request) {
        HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        Map<String, Object> body = text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of();
        return new Reply(response.statusCode(), body, text, response.headers().firstValue("Content-Type").orElse(""));
    }
}
