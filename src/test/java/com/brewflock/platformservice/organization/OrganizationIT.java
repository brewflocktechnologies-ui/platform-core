package com.brewflock.platformservice.organization;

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

/** Organizations and workspaces over real HTTP, on platform-db's schema as the least-privilege role. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationIT {

    private final HttpClient http = HttpClient.newHttpClient();
    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int port;

    private Person owner;
    private String tenant;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void aTenantWithItsOwner() {
        owner = person();
        tenant = tenantOwnedBy(owner);
    }

    private record Person(String token, String userId) {
    }

    private record Reply(int status, Map<String, Object> body, String text) {
        String string(String field) {
            return String.valueOf(body.get(field));
        }
    }

    // ---- the demonstration of the work item ----

    @Test
    void workspaceAccessIsExplicitAndEndsWithItsParents() {
        Person b = person();
        String organization = organization("Org A");
        String one = workspace(organization, "A1");
        String two = workspace(organization, "A2");
        String tenantMembership = tenantMember(b);

        // Not in the organization yet: cannot be put in a workspace
        assertThat(addMember("/api/v1/workspaces/" + one, b, "MEMBER", owner).status()).isEqualTo(422);
        String inOrganization = addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner).string("id");
        // Organization membership alone opens no workspace
        assertThat(enter(b, one)).isEqualTo(403);
        String inOne = addMember("/api/v1/workspaces/" + one, b, "MEMBER", owner).string("id");

        assertThat(enter(b, one)).isEqualTo(200);
        assertThat(enter(b, two)).isEqualTo(403);
        assertThat(get("/api/v1/me/workspaces", b).text()).contains(one).doesNotContain(two);
        // Not even the tenant's owner enters without being added
        assertThat(enter(owner, one)).isEqualTo(403);
        assertThat(get("/api/v1/workspaces/" + one, owner).status()).isEqualTo(200);

        assertThat(call("DELETE", "/api/v1/workspaces/" + one + "/memberships/" + inOne, owner, null)
                .string("status")).isEqualTo("REVOKED");
        assertThat(enter(b, one)).isEqualTo(403);
        assertThat(addMember("/api/v1/workspaces/" + one, b, "MEMBER", owner).string("id")).isEqualTo(inOne);
        assertThat(enter(b, one)).isEqualTo(200);

        call("DELETE", "/api/v1/organizations/" + organization + "/memberships/" + inOrganization, owner, null);
        assertThat(enter(b, one)).isEqualTo(403);
        assertThat(activeWorkspaceMemberships(b)).isZero();
        // Coming back to the organization restores no workspace
        addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner);
        assertThat(enter(b, one)).isEqualTo(403);
        addMember("/api/v1/workspaces/" + one, b, "MEMBER", owner);
        assertThat(enter(b, one)).isEqualTo(200);

        // Ending the tenant membership ends everything below it, in the same transaction
        assertThat(call("DELETE", "/api/v1/memberships/" + tenantMembership, owner, null).status()).isEqualTo(200);
        assertThat(enter(b, one)).isEqualTo(403);
        assertThat(activeWorkspaceMemberships(b)).isZero();
        assertThat(count("SELECT count(*) FROM platform.organization_membership WHERE user_id = ?::uuid "
                + "AND status = 'ACTIVE'", b.userId())).isZero();
        assertThat(admin.queryForList("SELECT action FROM platform.tenant_audit_event WHERE tenant_id = ?::uuid",
                String.class, tenant))
                .contains("organization.created", "workspace.created", "organization_membership.added",
                        "organization_membership.revoked", "workspace_membership.added",
                        "workspace_membership.revoked", "membership.revoked");
    }

    // ---- who may manage what ----

    @Test
    void administrationFlowsDownAndNeverUpOrAcross() {
        Person orgAdmin = person();
        Person workspaceAdmin = person();
        Person member = person();
        for (Person person : List.of(orgAdmin, workspaceAdmin, member)) {
            tenantMember(person);
        }
        String organization = organization("Mine");
        String other = organization("Other");
        String workspace = workspace(organization, "W");
        String elsewhere = workspace(other, "Elsewhere");
        String adminMembership =
                addMember("/api/v1/organizations/" + organization, orgAdmin, "ADMIN", owner).string("id");
        addMember("/api/v1/organizations/" + organization, workspaceAdmin, "MEMBER", owner);
        addMember("/api/v1/organizations/" + organization, member, "MEMBER", owner);
        addMember("/api/v1/workspaces/" + workspace, workspaceAdmin, "ADMIN", owner);

        // A tenant member with no other role creates nothing and sees only their organizations
        assertThat(create("/api/v1/organizations", "Nope", member).status()).isEqualTo(403);
        assertThat(get("/api/v1/organizations", member).text()).contains(organization).doesNotContain(other);
        assertThat(get("/api/v1/organizations/" + other, member).status()).isEqualTo(403);
        assertThat(get("/api/v1/organizations/" + organization + "/memberships", member).status()).isEqualTo(403);
        assertThat(get("/api/v1/workspaces/" + workspace, member).status()).isEqualTo(403);
        assertThat(get("/api/v1/organizations/" + organization + "/workspaces", member).text())
                .doesNotContain(workspace);

        // An organization admin manages that organization and its workspaces, not the next one
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "Own", orgAdmin).status())
                .isEqualTo(201);
        assertThat(create("/api/v1/organizations/" + other + "/workspaces", "Foreign", orgAdmin).status())
                .isEqualTo(403);
        assertThat(get("/api/v1/workspaces/" + elsewhere, orgAdmin).status()).isEqualTo(403);
        assertThat(call("POST", "/api/v1/organizations/" + organization + "/suspend", orgAdmin, null).status())
                .isEqualTo(403);
        assertThat(call("POST", "/api/v1/workspaces/" + workspace + "/suspend", orgAdmin, null).status())
                .isEqualTo(200);
        assertThat(call("POST", "/api/v1/workspaces/" + workspace + "/activate", orgAdmin, null).status())
                .isEqualTo(200);

        // A workspace admin manages that workspace's members and name, not its lifecycle or siblings
        assertThat(addMember("/api/v1/workspaces/" + workspace, member, "MEMBER", workspaceAdmin).status())
                .isEqualTo(200);
        assertThat(call("PATCH", "/api/v1/workspaces/" + workspace, workspaceAdmin, "{\"name\":\"Renamed\"}")
                .string("name")).isEqualTo("Renamed");
        assertThat(call("POST", "/api/v1/workspaces/" + workspace + "/archive", workspaceAdmin, null).status())
                .isEqualTo(403);
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "No", workspaceAdmin).status())
                .isEqualTo(403);

        // A revoked organization admin loses it on the next request
        call("DELETE", "/api/v1/organizations/" + organization + "/memberships/" + adminMembership, owner, null);
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "Late", orgAdmin).status())
                .isEqualTo(403);
    }

    @Test
    void aRoleChangeAppliesOnTheNextRequestAndAMembershipStaysWithItsParent() {
        Person b = person();
        tenantMember(b);
        String organization = organization("Roles");
        String other = organization("Other");
        String membership = addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner).string("id");
        String path = "/api/v1/organizations/" + organization + "/memberships/" + membership;

        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "No", b).status()).isEqualTo(403);
        assertThat(call("PATCH", path, b, "{\"role\":\"ADMIN\"}").status()).isEqualTo(403);
        assertThat(call("PATCH", path, owner, "{\"role\":\"ADMIN\"}").string("role")).isEqualTo("ADMIN");
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "Yes", b).status()).isEqualTo(201);
        assertThat(call("PATCH", path, owner, "{\"role\":\"MEMBER\"}").string("role")).isEqualTo("MEMBER");
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "No", b).status()).isEqualTo(403);

        String wrong = "/api/v1/organizations/" + other + "/memberships/" + membership;
        assertThat(call("PATCH", wrong, owner, "{\"role\":\"ADMIN\"}").status()).isEqualTo(404);
        assertThat(call("DELETE", wrong, owner, null).status()).isEqualTo(404);
    }

    @Test
    void anOrganizationRevocationRacingAWorkspaceAddLeavesNoAccess() {
        for (int round = 0; round < 6; round++) {
            Person b = person();
            tenantMember(b);
            String organization = organization("Race");
            String workspace = workspace(organization, "W");
            String membership = addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner).string("id");

            var revoke = http.sendAsync(request("DELETE", "/api/v1/organizations/" + organization + "/memberships/"
                    + membership, owner, tenant, null, null), HttpResponse.BodyHandlers.ofString());
            var add = http.sendAsync(request("POST", "/api/v1/workspaces/" + workspace + "/memberships", owner, tenant,
                    null, "{\"userId\":\"" + b.userId() + "\",\"role\":\"MEMBER\"}"),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(revoke.join().statusCode()).isEqualTo(200);
            assertThat(add.join().statusCode()).isIn(200, 422);
            assertThat(activeWorkspaceMemberships(b)).isZero();
            assertThat(enter(b, workspace)).isEqualTo(403);
        }
    }

    @Test
    void anAdminOfASuspendedPlaceCanStillRemoveAccessButNotGiveIt() {
        Person orgAdmin = person();
        Person b = person();
        tenantMember(orgAdmin);
        tenantMember(b);
        String organization = organization("Suspended");
        addMember("/api/v1/organizations/" + organization, orgAdmin, "ADMIN", owner);
        String membership = addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner).string("id");
        String workspace = workspace(organization, "W");
        call("POST", "/api/v1/organizations/" + organization + "/suspend", owner, null);

        assertThat(addMember("/api/v1/workspaces/" + workspace, b, "MEMBER", orgAdmin).status()).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/organizations/" + organization + "/memberships/" + membership, orgAdmin,
                null).status()).isEqualTo(200);

        call("POST", "/api/v1/workspaces/" + workspace + "/suspend", owner, null);
        call("POST", "/api/v1/organizations/" + organization + "/archive", owner, null);
        assertThat(call("POST", "/api/v1/workspaces/" + workspace + "/activate", owner, null).status()).isEqualTo(409);
    }

    // ---- lifecycle ----

    @Test
    void aSuspendedOrArchivedPlaceIsClosedButAccessCanStillBeRemoved() {
        Person b = person();
        tenantMember(b);
        String organization = organization("Life");
        String workspace = workspace(organization, "W");
        addMember("/api/v1/organizations/" + organization, b, "MEMBER", owner);
        String inWorkspace = addMember("/api/v1/workspaces/" + workspace, b, "MEMBER", owner).string("id");

        call("POST", "/api/v1/workspaces/" + workspace + "/suspend", owner, null);
        assertThat(enter(b, workspace)).isEqualTo(403);
        assertThat(call("PATCH", "/api/v1/workspaces/" + workspace, owner, "{\"name\":\"x\"}").status()).isEqualTo(409);
        call("POST", "/api/v1/workspaces/" + workspace + "/activate", owner, null);
        assertThat(enter(b, workspace)).isEqualTo(200);

        call("POST", "/api/v1/organizations/" + organization + "/suspend", owner, null);
        assertThat(enter(b, workspace)).isEqualTo(403);
        assertThat(create("/api/v1/organizations/" + organization + "/workspaces", "x", owner).status())
                .isEqualTo(409);
        assertThat(call("DELETE", "/api/v1/workspaces/" + workspace + "/memberships/" + inWorkspace, owner, null)
                .status()).isEqualTo(200);
        call("POST", "/api/v1/organizations/" + organization + "/activate", owner, null);

        assertThat(call("POST", "/api/v1/organizations/" + organization + "/archive", owner, null).string("status"))
                .isEqualTo("ARCHIVED");
        assertThat(call("POST", "/api/v1/organizations/" + organization + "/activate", owner, null).status())
                .isEqualTo(409);
    }

    // ---- isolation, idempotency, concurrency ----

    @Test
    void nothingIsReachableAcrossTenants() {
        String organization = organization("Private");
        String workspace = workspace(organization, "W");
        Person stranger = person();
        String theirs = tenantOwnedBy(stranger);

        assertThat(send(request("GET", "/api/v1/organizations/" + organization, stranger, theirs, null, null))
                .status()).isEqualTo(404);
        assertThat(send(request("GET", "/api/v1/workspaces/" + workspace, stranger, theirs, null, null))
                .status()).isEqualTo(404);
        assertThat(send(request("GET", "/api/v1/organizations/" + organization, stranger, tenant, null, null))
                .status()).isEqualTo(403);
        // A user of another tenant cannot be added here
        assertThat(addMember("/api/v1/organizations/" + organization, stranger, "MEMBER", owner).status())
                .isEqualTo(422);
    }

    @Test
    void creatingIsIdempotentAndConcurrentAddsMakeOneMembership() {
        String key = "key-" + UUID.randomUUID();
        Reply first = send(request("POST", "/api/v1/organizations", owner, tenant, key, "{\"name\":\"Once\"}"));
        Reply again = send(request("POST", "/api/v1/organizations", owner, tenant, key, "{\"name\":\"Once\"}"));

        assertThat(first.status()).isEqualTo(201);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.string("id")).isEqualTo(first.string("id"));
        assertThat(send(request("POST", "/api/v1/organizations", owner, tenant, key, "{\"name\":\"Else\"}")).status())
                .isEqualTo(422);

        Person b = person();
        tenantMember(b);
        String path = "/api/v1/organizations/" + first.string("id") + "/memberships";
        String body = "{\"userId\":\"" + b.userId() + "\",\"role\":\"MEMBER\"}";
        var calls = java.util.stream.IntStream.range(0, 6)
                .mapToObj(i -> http.sendAsync(request("POST", path, owner, tenant, null, body),
                        HttpResponse.BodyHandlers.ofString()))
                .toList();

        assertThat(calls.stream().map(c -> c.join().statusCode())).containsOnly(200);
        assertThat(count("SELECT count(*) FROM platform.organization_membership WHERE user_id = ?::uuid", b.userId()))
                .isEqualTo(1);
    }

    // ---- helpers ----

    private Person person() {
        String token = TestIssuer.token("person-" + UUID.randomUUID());
        var reply = send(HttpRequest.newBuilder(uri("/api/v1/me")).header("Authorization", "Bearer " + token).build());
        return new Person(token, reply.string("userId"));
    }

    private String tenantOwnedBy(Person person) {
        var platformAdmin = new Person(TestIssuer.token("admin-" + UUID.randomUUID(), "platform-admin"), null);
        String body = "{\"tenantKey\":\"t-" + UUID.randomUUID().toString().substring(0, 20)
                + "\",\"name\":\"T\",\"ownerUserId\":\"" + person.userId() + "\"}";
        Reply reply = send(request("POST", "/api/v1/tenants", platformAdmin, null, "key-" + UUID.randomUUID(), body));
        assertThat(reply.status()).isEqualTo(201);
        return reply.string("id");
    }

    private String tenantMember(Person person) {
        Reply reply = call("POST", "/api/v1/memberships", owner,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"MEMBER\"}");
        assertThat(reply.status()).isEqualTo(200);
        return reply.string("id");
    }

    private Reply create(String path, String name, Person as) {
        return send(request("POST", path, as, tenant, "key-" + UUID.randomUUID(), "{\"name\":\"" + name + "\"}"));
    }

    private String organization(String name) {
        Reply reply = create("/api/v1/organizations", name, owner);
        assertThat(reply.status()).isEqualTo(201);
        return reply.string("id");
    }

    private String workspace(String organization, String name) {
        Reply reply = create("/api/v1/organizations/" + organization + "/workspaces", name, owner);
        assertThat(reply.status()).isEqualTo(201);
        return reply.string("id");
    }

    private Reply addMember(String parentPath, Person person, String role, Person as) {
        return call("POST", parentPath + "/memberships", as,
                "{\"userId\":\"" + person.userId() + "\",\"role\":\"" + role + "\"}");
    }

    private int enter(Person person, String workspace) {
        return get("/api/v1/workspaces/" + workspace + "/context", person).status();
    }

    private int activeWorkspaceMemberships(Person person) {
        return count("SELECT count(*) FROM platform.workspace_membership WHERE user_id = ?::uuid AND status = 'ACTIVE'",
                person.userId());
    }

    private int count(String sql, String argument) {
        return admin.queryForObject(sql, Integer.class, argument);
    }

    private Reply get(String path, Person as) {
        return call("GET", path, as, null);
    }

    private Reply call(String method, String path, Person as, String body) {
        return send(request(method, path, as, tenant, null, body));
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpRequest request(String method, String path, Person as, String tenantId, String key, String body) {
        var request = HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + as.token())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (tenantId != null) {
            request.header("X-Tenant-ID", tenantId);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return request.build();
    }

    private Reply send(HttpRequest request) {
        HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        return new Reply(response.statusCode(),
                text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of(), text);
    }
}
