package com.brewflock.platformservice.designsystem;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.ApiClient.Reply;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Publishing, listing and rolling back versions over real HTTP on the real schema. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DesignVersionIT {

    private static final String BASE = "/api/v1/design-systems";
    private static final String CSS = ":root{--a:1}\\n";

    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int port;

    private ApiClient api;
    private Person platformAdmin;
    private Person owner;
    private String tenant;
    private String key;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void aSystem() {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
        key = admin.queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid", String.class, tenant);
        api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");
        assertThat(call("POST", BASE, "{\"systemId\":\"" + key + "\",\"label\":\"L\"}").status()).isEqualTo(201);
    }

    private Reply call(String method, String path, String body) {
        return api.call(method, path, owner, tenant, body);
    }

    private static String publishBody(String version, String css) {
        return "{\"version\":\"" + version + "\",\"canonicalVersion\":\"" + version + "\",\"reason\":\"PUBLISH\","
                + "\"label\":\"L\",\"input\":{\"z\":1,\"a\":2},\"tokensCss\":\"" + css + "\","
                + "\"tokensJson\":\"{\\\"b\\\":1,\\\"a\\\":2}\",\"manifestJson\":\"{\\\"v\\\":\\\"" + version + "\\\"}\"}";
    }

    private Reply publish(String version) {
        return call("POST", BASE + "/" + key + "/versions", publishBody(version, CSS));
    }

    private Reply publishWithKey(String version, String idempotencyKey) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + BASE + "/" + key + "/versions"))
                .header("Authorization", "Bearer " + owner.token()).header("X-Tenant-ID", tenant)
                .header("Content-Type", "application/json").header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(publishBody(version, CSS))).build();
        HttpResponse<String> response = HttpClient.newHttpClient().sendAsync(request,
                HttpResponse.BodyHandlers.ofString()).join();
        return new Reply(response.statusCode(), org.springframework.boot.json.JsonParserFactory.getJsonParser()
                .parseMap(response.body()), response.body());
    }

    private void assertRefused(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.string("code")).isEqualTo(code);
    }

    @Test
    void publishingStoresTheBytesMovesThePointerAndOpensTheDirectory() {
        Reply published = publish("1.0.0");

        assertThat(published.status()).as(published.text()).isEqualTo(201);
        assertThat(published.body()).containsEntry("version", "1.0.0").containsEntry("current", true)
                .containsEntry("tokensCss", ":root{--a:1}\n")
                .containsEntry("tokensJson", "{\"b\":1,\"a\":2}");
        assertThat(admin.queryForObject("SELECT current_version FROM platform.design_system WHERE system_id = ?",
                String.class, key)).isEqualTo("1.0.0");
        assertThat(admin.queryForObject("SELECT published FROM platform.design_system_directory WHERE system_id = ?",
                Boolean.class, key)).isTrue();
        // the input keeps its key order, the artifacts their exact text
        assertThat(admin.queryForObject("SELECT input FROM platform.design_system_version WHERE version = '1.0.0' "
                + "AND tenant_id = ?::uuid", String.class, tenant)).isEqualTo("{\"z\":1,\"a\":2}");
        assertThat(admin.queryForObject("SELECT manifest_json FROM platform.design_system_version "
                + "WHERE tenant_id = ?::uuid", String.class, tenant)).isEqualTo("{\"v\":\"1.0.0\"}");
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.tenant_audit_event WHERE tenant_id = ?::uuid "
                + "AND action = 'design_system.published'", Integer.class, tenant)).isEqualTo(1);
    }

    @Test
    void aVersionIsPublishedOnce() {
        assertThat(publish("1.0.0").status()).isEqualTo(201);

        assertRefused(publish("1.0.0"), 409, "DESIGN_VERSION_EXISTS");
    }

    @Test
    void repeatingAKeyReturnsTheFirstAnswerAndAChangedBodyIsRefused() {
        Reply first = publishWithKey("1.0.0", "publish-key-1");
        Reply again = publishWithKey("1.0.0", "publish-key-1");

        assertThat(first.status()).as(first.text()).isEqualTo(201);
        assertThat(again.status()).as(again.text()).isEqualTo(201);
        assertThat(again.text()).isEqualTo(first.text());
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_version WHERE tenant_id = ?::uuid",
                Integer.class, tenant)).isEqualTo(1);
        assertThat(publishWithKey("1.0.1", "publish-key-1").status()).isEqualTo(422);
        assertThat(publishWithKey("1.0.2", "short").status()).isEqualTo(422);
    }

    @Test
    void listingIsNewestFirstAndRollbackOnlyMovesThePointer() {
        publish("1.0.0");
        publish("1.1.0");

        Reply list = call("GET", BASE + "/" + key + "/versions", null);
        assertThat(list.text()).containsSubsequence("\"version\":\"1.1.0\"", "\"version\":\"1.0.0\"");
        assertThat(call("GET", BASE, null).text()).contains("\"currentVersion\":\"1.1.0\"");

        Reply back = call("PUT", BASE + "/" + key + "/current", "{\"version\":\"1.0.0\"}");
        assertThat(back.status()).as(back.text()).isEqualTo(200);
        assertThat(back.body()).containsEntry("version", "1.0.0").containsEntry("current", true);
        assertThat(call("GET", BASE, null).text()).contains("\"currentVersion\":\"1.0.0\"");
        assertThat(call("GET", BASE + "/" + key + "/versions/1.1.0", null).body()).containsEntry("current", false);
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_version WHERE tenant_id = ?::uuid",
                Integer.class, tenant)).isEqualTo(2);
        assertRefused(call("PUT", BASE + "/" + key + "/current", "{\"version\":\"9.9.9\"}"), 409,
                "DESIGN_VERSION_UNPUBLISHED");
    }

    @Test
    void badArtifactsAndUnknownThingsAreRefused() {
        assertRefused(call("POST", BASE + "/" + key + "/versions", publishBody("1.0.0", CSS)
                .replace("{\\\"b\\\":1,\\\"a\\\":2}", "not json")), 422, "DESIGN_ARTIFACT_INVALID");
        assertRefused(call("POST", BASE + "/" + key + "/versions", publishBody("1.0.0", CSS)
                .replace("{\\\"v\\\":\\\"1.0.0\\\"}", "[]")), 422, "DESIGN_ARTIFACT_INVALID");
        assertRefused(call("POST", BASE + "/" + key + "/versions", publishBody("1.0.0", "x".repeat(1_048_577))),
                413, "DESIGN_ARTIFACT_TOO_LARGE");
        assertThat(call("POST", BASE + "/" + key + "/versions", publishBody("../x", CSS)).status()).isEqualTo(400);
        assertRefused(call("POST", BASE + "/nope/versions", publishBody("1.0.0", CSS)), 404, "DESIGN_NOT_FOUND");
        assertRefused(call("GET", BASE + "/" + key + "/versions/2.0.0", null), 404, "DESIGN_VERSION_NOT_FOUND");
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_version WHERE tenant_id = ?::uuid",
                Integer.class, tenant)).isZero();
    }

    @Test
    void aRemovedSystemPublishesNothingAndAnotherTenantSeesNothing() {
        publish("1.0.0");
        Person second = api.person();
        String other = api.tenantOwnedBy(platformAdmin, second);
        api.call("PUT", "/api/v1/tenants/" + other + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");

        assertRefused(api.call("GET", BASE + "/" + key + "/versions/1.0.0", second, other, null), 404,
                "DESIGN_NOT_FOUND");
        assertThat(call("DELETE", BASE + "/" + key + "?confirm=" + key, null).status()).isEqualTo(204);
        assertRefused(publish("1.1.0"), 404, "DESIGN_NOT_FOUND");
        assertRefused(call("GET", BASE + "/" + key + "/versions", null), 404, "DESIGN_NOT_FOUND");
    }
}
