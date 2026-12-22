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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The all-tenants catalogue: platform administrators only, published systems only, from every tenant. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogIT {

    private static final String CATALOG = "/api/v1/design-systems/catalog";

    private final JdbcTemplate admin = PlatformDatabase.start().admin();

    @LocalServerPort
    private int port;

    private ApiClient api;
    private Person platformAdmin;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeEach
    void anApi() {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
    }

    private String publishedTenant(String... systemSuffixes) {
        Person owner = api.person();
        String tenant = api.tenantOwnedBy(platformAdmin, owner);
        String key = admin.queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid", String.class,
                tenant);
        api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");
        for (String suffix : systemSuffixes) {
            String id = key + suffix;
            assertThat(api.call("POST", "/api/v1/design-systems", owner, tenant, "{\"systemId\":\"" + id + "\"}")
                    .status()).isEqualTo(201);
            var published = api.call("POST", "/api/v1/design-systems/" + id + "/versions", owner, tenant,
                    "{\"version\":\"2.0.0\",\"canonicalVersion\":\"2.0.0\",\"reason\":\"PUBLISH\",\"label\":\"Label "
                            + id + "\",\"input\":{},\"tokensCss\":\"\",\"tokensJson\":\"{}\","
                            + "\"manifestJson\":\"{\\\"extends\\\":\\\"base\\\"}\"}");
            assertThat(published.status()).as(published.text()).isEqualTo(201);
        }
        return key;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> systems(ApiClient.Reply reply) {
        return (List<Map<String, Object>>) reply.body().get("systems");
    }

    @Test
    void aPlatformAdministratorSeesThePublishedSystemsOfEveryTenant() {
        String first = publishedTenant("", "--dark");
        String second = publishedTenant("");
        // Created but never published: not in the catalogue
        Person owner = api.person();
        String quiet = api.tenantOwnedBy(platformAdmin, owner);
        api.call("PUT", "/api/v1/tenants/" + quiet + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");
        String quietKey = admin.queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid",
                String.class, quiet);
        api.call("POST", "/api/v1/design-systems", owner, quiet, "{\"systemId\":\"" + quietKey + "\"}");

        var reply = api.call("GET", CATALOG, platformAdmin, null, null);

        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.body()).containsKey("generatedAt");
        var all = systems(reply);
        assertThat(all).extracting(s -> s.get("id")).contains(first, first + "--dark", second)
                .doesNotContain(quietKey);
        var dark = all.stream().filter(s -> (first + "--dark").equals(s.get("id"))).findFirst().orElseThrow();
        assertThat(dark).containsEntry("label", "Label " + first + "--dark").containsEntry("version", "2.0.0")
                .containsEntry("canonicalVersion", "2.0.0").containsEntry("kind", "tenant")
                .containsEntry("default", false);
        assertThat(dark.get("assets")).isEqualTo(Map.of(
                "tokens.css", "/api/v1/public/ds/" + first + "--dark/2.0.0/tokens.css",
                "tokens.json", "/api/v1/public/ds/" + first + "--dark/2.0.0/tokens.json",
                "manifest.json", "/api/v1/public/ds/" + first + "--dark/2.0.0/manifest.json"));
        assertThat(((Map<?, ?>) dark.get("tenant")).get("key")).isEqualTo(first);
        var own = all.stream().filter(s -> first.equals(s.get("id"))).findFirst().orElseThrow();
        assertThat(own).containsEntry("default", true);
    }

    @Test
    void aRemovedSystemAndASuspendedTenantLeaveTheCatalogue() {
        String key = publishedTenant("", "--old");
        String tenantId = admin.queryForObject("SELECT id::text FROM platform.tenant WHERE tenant_key = ?", String.class,
                key);
        var member = api.call("GET", CATALOG, platformAdmin, null, null);
        assertThat(systems(member)).extracting(s -> s.get("id")).contains(key + "--old");

        admin.update("UPDATE platform.design_system SET deleted_at = now() WHERE system_id = ?", key + "--old");
        assertThat(systems(api.call("GET", CATALOG, platformAdmin, null, null))).extracting(s -> s.get("id"))
                .contains(key).doesNotContain(key + "--old");

        admin.update("UPDATE platform.tenant SET status = 'SUSPENDED' WHERE id = ?::uuid", tenantId);
        try {
            assertThat(systems(api.call("GET", CATALOG, platformAdmin, null, null))).extracting(s -> s.get("id"))
                    .doesNotContain(key);
        } finally {
            admin.update("UPDATE platform.tenant SET status = 'ACTIVE' WHERE id = ?::uuid", tenantId);
        }
    }

    @Test
    void everyoneElseIsRefused() {
        Person member = api.person();
        String tenant = api.tenantOwnedBy(platformAdmin, member);

        assertThat(api.call("GET", CATALOG, member, tenant, null).status()).isEqualTo(403);
        assertThat(api.call("GET", CATALOG, member, null, null).status()).isEqualTo(403);
    }
}
