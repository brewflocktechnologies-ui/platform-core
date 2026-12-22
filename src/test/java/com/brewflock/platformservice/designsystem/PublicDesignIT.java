package com.brewflock.platformservice.designsystem;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/** The public reads: no token, the published files and fonts only, from any origin. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicDesignIT {

    private static final String PUBLIC = "/api/v1/public";
    private static final String CSS = ":root{--a:1}\\n";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int port;

    private ApiClient api;
    private Person platformAdmin;
    private Person owner;
    private String tenant;
    private String key;
    private byte[] font;
    private String fontHash;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void aPublishedSystemWithAFont() throws Exception {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
        key = admin.queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid", String.class, tenant);
        api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");
        assertThat(api.call("POST", "/api/v1/design-systems", owner, tenant,
                "{\"systemId\":\"" + key + "\",\"label\":\"L\"}").status()).isEqualTo(201);
        font = new byte[300];
        Arrays.fill(font, (byte) 5);
        System.arraycopy("wOF2".getBytes(StandardCharsets.US_ASCII), 0, font, 0, 4);
        fontHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(font));
        var upload = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/design-fonts"))
                .header("Authorization", "Bearer " + owner.token()).header("X-Tenant-ID", tenant)
                .header("Content-Type", "font/woff2").POST(HttpRequest.BodyPublishers.ofByteArray(font)).build();
        assertThat(HTTP.send(upload, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(201);
        assertThat(publish(key, "1.0.0", "\"" + fontHash + "\"").status()).isEqualTo(201);
    }

    private ApiClient.Reply publish(String system, String version, String fonts) {
        return api.call("POST", "/api/v1/design-systems/" + system + "/versions", owner, tenant,
                "{\"version\":\"" + version + "\",\"canonicalVersion\":\"" + version + "\",\"reason\":\"PUBLISH\","
                        + "\"label\":\"L\",\"input\":{},\"tokensCss\":\"" + CSS + "\","
                        + "\"tokensJson\":\"{\\\"b\\\":1,\\\"a\\\":2}\",\"manifestJson\":\"{\\\"v\\\":\\\""
                        + version + "\\\"}\",\"fonts\":[" + fonts + "]}");
    }

    private HttpResponse<byte[]> get(String path, String... headers) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static String cache(HttpResponse<byte[]> response) {
        return String.join(" | ", response.headers().allValues("Cache-Control"));
    }

    @Test
    void thePointerAndTheFilesAreServedWithoutAToken() throws Exception {
        var pointer = get(PUBLIC + "/ds/" + key + "/current.json", "Origin", "https://example.test");
        assertThat(pointer.statusCode()).isEqualTo(200);
        assertThat(text(pointer)).isEqualTo("{\"version\":\"1.0.0\"}\n");
        assertThat(cache(pointer)).isEqualTo("max-age=60, public, stale-while-revalidate=600");
        assertThat(pointer.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
        assertThat(pointer.headers().firstValue("Content-Type").orElse("").replace(" ", ""))
                .isEqualToIgnoringCase("application/json;charset=utf-8");

        var css = get(PUBLIC + "/ds/" + key + "/1.0.0/tokens.css");
        assertThat(css.statusCode()).isEqualTo(200);
        assertThat(text(css)).isEqualTo(":root{--a:1}\n");
        assertThat(css.headers().firstValue("Content-Type").orElse("").replace(" ", ""))
                .isEqualToIgnoringCase("text/css;charset=utf-8");
        assertThat(cache(css)).contains("max-age=31536000", "public", "immutable");
        assertThat(text(get(PUBLIC + "/ds/" + key + "/1.0.0/tokens.json"))).isEqualTo("{\"b\":1,\"a\":2}");
        assertThat(text(get(PUBLIC + "/ds/" + key + "/1.0.0/manifest.json"))).isEqualTo("{\"v\":\"1.0.0\"}");
        assertThat(get(PUBLIC + "/ds/" + key + "/1.0.0/tokens.css", "Authorization", "Bearer not-a-token")
                .statusCode()).as("a bad token is ignored").isEqualTo(200);
    }

    @Test
    void aPublishedFontIsServedByTenantAndHash() throws Exception {
        var served = get(PUBLIC + "/fonts/" + key + "/" + fontHash + ".woff2", "Origin", "https://example.test");

        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.body()).isEqualTo(font);
        assertThat(served.headers().firstValue("Content-Type")).contains("font/woff2");
        assertThat(cache(served)).contains("max-age=31536000", "immutable");
        assertThat(served.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
        assertThat(get(PUBLIC + "/fonts/other-tenant/" + fontHash + ".woff2").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/fonts/" + key + "/" + "0".repeat(64) + ".woff2").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/fonts/" + key + "/" + fontHash).statusCode()).isEqualTo(404);
    }

    @Test
    void aDraftOnlyFontIsNotPublic() throws Exception {
        byte[] draft = Arrays.copyOf(font, 301);
        draft[300] = 9;
        var upload = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/design-fonts"))
                .header("Authorization", "Bearer " + owner.token()).header("X-Tenant-ID", tenant)
                .header("Content-Type", "font/woff2").POST(HttpRequest.BodyPublishers.ofByteArray(draft)).build();
        assertThat(HTTP.send(upload, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(201);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(draft));

        assertThat(get(PUBLIC + "/fonts/" + key + "/" + hash + ".woff2").statusCode()).isEqualTo(404);
    }

    @Test
    void rollbackMovesThePointerAndOldFilesStayAvailable() throws Exception {
        assertThat(publish(key, "1.1.0", "").status()).isEqualTo(201);
        assertThat(text(get(PUBLIC + "/ds/" + key + "/current.json"))).isEqualTo("{\"version\":\"1.1.0\"}\n");

        api.call("PUT", "/api/v1/design-systems/" + key + "/current", owner, tenant, "{\"version\":\"1.0.0\"}");

        assertThat(text(get(PUBLIC + "/ds/" + key + "/current.json"))).isEqualTo("{\"version\":\"1.0.0\"}\n");
        assertThat(get(PUBLIC + "/ds/" + key + "/1.1.0/tokens.css").statusCode()).isEqualTo(200);
    }

    @Test
    void unknownUnpublishedRemovedAndMalformedAreNotFound() throws Exception {
        assertThat(api.call("POST", "/api/v1/design-systems", owner, tenant,
                "{\"systemId\":\"" + key + "--wip\"}").status()).isEqualTo(201);

        assertThat(get(PUBLIC + "/ds/" + key + "--wip/current.json").statusCode()).as("never published").isEqualTo(404);
        assertThat(get(PUBLIC + "/ds/nope/current.json").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/ds/" + key + "/9.9.9/tokens.css").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/ds/" + key + "/1.0.0/secret.txt").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/ds/" + key + "/..%2F1.0.0/tokens.css").statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(get(PUBLIC + "/ds/Bad_Id/current.json").statusCode()).isEqualTo(404);

        assertThat(api.call("DELETE", "/api/v1/design-systems/" + key + "?confirm=" + key, owner, tenant, null)
                .status()).isEqualTo(204);
        assertThat(get(PUBLIC + "/ds/" + key + "/current.json").statusCode()).as("removed").isEqualTo(404);
        assertThat(get(PUBLIC + "/ds/" + key + "/1.0.0/tokens.css").statusCode()).isEqualTo(404);
        assertThat(get(PUBLIC + "/fonts/" + key + "/" + fontHash + ".woff2").statusCode()).isEqualTo(404);
    }

    @Test
    void aSuspendedTenantServesNothing() throws Exception {
        admin.update("UPDATE platform.tenant SET status = 'SUSPENDED' WHERE id = ?::uuid", tenant);
        try {
            assertThat(get(PUBLIC + "/ds/" + key + "/current.json").statusCode()).isEqualTo(404);
            assertThat(get(PUBLIC + "/ds/" + key + "/1.0.0/tokens.css").statusCode()).isEqualTo(404);
            assertThat(get(PUBLIC + "/fonts/" + key + "/" + fontHash + ".woff2").statusCode()).isEqualTo(404);
        } finally {
            admin.update("UPDATE platform.tenant SET status = 'ACTIVE' WHERE id = ?::uuid", tenant);
        }
        assertThat(get(PUBLIC + "/ds/" + key + "/current.json").statusCode()).isEqualTo(200);
    }

    @Test
    void theRoutesAreReadOnly() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PUBLIC + "/ds/" + key
                + "/current.json")).POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isIn(403, 405);
        var preflight = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PUBLIC + "/ds/" + key
                        + "/current.json")).method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://example.test").header("Access-Control-Request-Method", "GET").build();
        var answer = HTTP.send(preflight, HttpResponse.BodyHandlers.ofString());
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
    }
}
