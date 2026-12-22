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

/** Font files: upload, staff read, removal rules, quota, and publishing them with a version. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DesignFontIT {

    private static final String FONTS = "/api/v1/design-fonts";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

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
        assertThat(api.call("POST", "/api/v1/design-systems", owner, tenant,
                "{\"systemId\":\"" + key + "\",\"label\":\"L\"}").status()).isEqualTo(201);
    }

    private static byte[] font(int seed, int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) seed);
        System.arraycopy("wOF2".getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 4);
        return bytes;
    }

    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private HttpResponse<byte[]> send(String method, String path, Person as, String tenantId, byte[] body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + as.token()).header("X-Tenant-ID", tenantId)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        if (body != null) {
            request.header("Content-Type", "font/woff2");
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> upload(byte[] body) throws Exception {
        return send("POST", FONTS, owner, tenant, body);
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    @Test
    void anUploadIsHashedByTheServerAndReadBackByStaffOnly() throws Exception {
        byte[] file = font(1, 5000);

        var stored = upload(file);

        assertThat(stored.statusCode()).as(text(stored)).isEqualTo(201);
        assertThat(text(stored)).contains("\"sha256\":\"" + sha(file) + "\"", "\"sizeBytes\":5000",
                "\"published\":false");
        var again = upload(file);
        assertThat(again.statusCode()).isEqualTo(201);
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_font WHERE tenant_id = ?::uuid",
                Integer.class, tenant)).isEqualTo(1);

        var read = send("GET", FONTS + "/" + sha(file), owner, tenant, null);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(read.body()).isEqualTo(file);
        assertThat(read.headers().firstValue("Content-Type")).contains("font/woff2");
        assertThat(read.headers().allValues("Cache-Control").toString()).contains("no-store");

        Person second = api.person();
        String other = api.tenantOwnedBy(platformAdmin, second);
        api.call("PUT", "/api/v1/tenants/" + other + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");
        assertThat(send("GET", FONTS + "/" + sha(file), second, other, null).statusCode()).isEqualTo(404);
    }

    @Test
    void onlyWoff2UnderTwoMiBIsAccepted() throws Exception {
        assertThat(upload(new byte[]{1, 2, 3, 4, 5}).statusCode()).isEqualTo(422);
        assertThat(upload(new byte[0]).statusCode()).isGreaterThanOrEqualTo(400);
        var tooLarge = upload(font(2, 2_097_153));
        assertThat(tooLarge.statusCode()).as(text(tooLarge)).isEqualTo(413);
        assertThat(upload(font(3, 2_097_152)).statusCode()).isEqualTo(201);
    }

    @Test
    void aTenantMayKeepTenFilesAndAFileIsCountedOnce() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(upload(font(10 + i, 100)).statusCode()).isEqualTo(201);
        }
        assertThat(upload(font(10, 100)).statusCode()).as("the same bytes again").isEqualTo(201);

        var eleventh = upload(font(99, 100));
        assertThat(eleventh.statusCode()).as(text(eleventh)).isEqualTo(409);
        assertThat(text(eleventh)).contains("DESIGN_FONT_QUOTA");

        // removing one makes room, and a removed file comes back when it is uploaded again
        assertThat(send("DELETE", FONTS + "/" + sha(font(10, 100)), owner, tenant, null).statusCode()).isEqualTo(204);
        assertThat(upload(font(99, 100)).statusCode()).isEqualTo(201);
        assertThat(upload(font(10, 100)).statusCode()).isEqualTo(409);
    }

    @Test
    void theTotalSizeIsLimitedToTenMiB() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(upload(font(40 + i, 2_097_152)).statusCode()).isEqualTo(201);
        }
        var over = upload(font(60, 100));
        assertThat(over.statusCode()).as(text(over)).isEqualTo(409);
    }

    @Test
    void aVersionPublishesItsFontsAndAPublishedFontStays() throws Exception {
        byte[] file = font(7, 300);
        String hash = sha(file);
        upload(file);

        var missing = api.call("POST", "/api/v1/design-systems/" + key + "/versions", owner, tenant,
                publish("1.0.0", "\"" + "0".repeat(64) + "\""));
        assertThat(missing.status()).as(missing.text()).isEqualTo(422);
        assertThat(missing.string("code")).isEqualTo("DESIGN_FONT_MISSING");
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_version "
                + "WHERE tenant_id = ?::uuid", Integer.class, tenant)).isZero();

        var published = api.call("POST", "/api/v1/design-systems/" + key + "/versions", owner, tenant,
                publish("1.0.0", "\"" + hash + "\""));
        assertThat(published.status()).as(published.text()).isEqualTo(201);
        assertThat(admin.queryForObject("SELECT published_at IS NOT NULL FROM platform.design_system_font "
                + "WHERE tenant_id = ?::uuid", Boolean.class, tenant)).isTrue();

        var removed = send("DELETE", FONTS + "/" + hash, owner, tenant, null);
        assertThat(removed.statusCode()).isEqualTo(409);
        assertThat(text(removed)).contains("DESIGN_FONT_PUBLISHED");
        assertThat(upload(file).statusCode()).isEqualTo(201);
        assertThat(text(upload(file))).contains("\"published\":true");
    }

    private static String publish(String version, String fonts) {
        return "{\"version\":\"" + version + "\",\"canonicalVersion\":\"" + version + "\",\"reason\":\"PUBLISH\","
                + "\"label\":\"L\",\"input\":{},\"tokensCss\":\"\",\"tokensJson\":\"{}\",\"manifestJson\":\"{}\","
                + "\"fonts\":[" + fonts + "]}";
    }
}
