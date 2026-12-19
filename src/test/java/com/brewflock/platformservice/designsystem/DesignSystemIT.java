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

import static org.assertj.core.api.Assertions.assertThat;

/** A tenant's design systems over real HTTP on the real schema: gating, ids, drafts and soft removal. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DesignSystemIT {

    private static final String BASE = "/api/v1/design-systems";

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
    void aTenantOnAPlanWithTheStudio() {
        api = new ApiClient(port);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
        key = admin.queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid", String.class, tenant);
        plan("PROFESSIONAL");
    }

    private void plan(String plan) {
        Reply reply = api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"" + plan + "\",\"status\":\"ACTIVE\"}");
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
    }

    private Reply call(String method, String path, String body) {
        return api.call(method, path, owner, tenant, body);
    }

    private Reply create(String id) {
        return call("POST", BASE, "{\"systemId\":\"" + id + "\",\"label\":\"L\"}");
    }

    private void assertRefused(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.string("code")).isEqualTo(code);
    }

    @Test
    void aPlanWithoutTheStudioIsRefused() {
        plan("STARTER");

        assertRefused(create(key), 403, "DESIGN_NOT_AVAILABLE");
        assertRefused(call("GET", BASE, null), 403, "DESIGN_NOT_AVAILABLE");
    }

    @Test
    void aSystemIsCreatedListedAndRenamed() {
        Reply created = create(key);
        assertThat(created.status()).as(created.text()).isEqualTo(201);
        assertThat(created.body()).containsEntry("systemId", key).containsEntry("isDefault", true)
                .containsEntry("label", "L").containsEntry("currentVersion", null);
        Reply variant = create(key + "--dark");
        assertThat(variant.body()).containsEntry("isDefault", false);

        assertThat(call("GET", BASE, null).text()).contains("\"systemId\":\"" + key + "\"")
                .contains("\"systemId\":\"" + key + "--dark\"");
        Reply renamed = call("PATCH", BASE + "/" + key + "--dark", "{\"label\":\"Night\"}");
        assertThat(renamed.body()).containsEntry("label", "Night");
        assertThat(admin.queryForObject("SELECT published FROM platform.design_system_directory WHERE system_id = ?",
                Boolean.class, key + "--dark")).isFalse();
    }

    @Test
    void anIdMustBelongToTheTenantAndBeNewAndWellFormed() {
        assertThat(create(key).status()).isEqualTo(201);

        assertRefused(create(key), 409, "DESIGN_EXISTS");
        assertRefused(create("other-tenant"), 422, "DESIGN_INVALID_ID");
        assertThat(create(key + "--").status()).isEqualTo(400);
        assertThat(create("Bad_Id").status()).isEqualTo(400);
    }

    @Test
    void aDraftKeepsItsKeyOrderAndIsNullBeforeTheFirstSave() {
        create(key);
        assertThat(call("GET", BASE + "/" + key + "/draft", null).text()).isEqualTo("{\"input\":null,\"updatedAt\":null}");

        Reply saved = call("PUT", BASE + "/" + key + "/draft", "{\"input\":{\"zeta\":1,\"alpha\":{\"b\":2,\"a\":3}}}");
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT draft_input FROM platform.design_system WHERE system_id = ?",
                String.class, key)).isEqualTo("{\"zeta\":1,\"alpha\":{\"b\":2,\"a\":3}}");
        assertThat(call("GET", BASE + "/" + key + "/draft", null).text()).contains("{\"zeta\":1,\"alpha\":{\"b\":2,\"a\":3}}");
    }

    @Test
    void aDraftOver256KiBIsRefused() {
        create(key);

        Reply reply = call("PUT", BASE + "/" + key + "/draft", "{\"input\":{\"x\":\"" + "x".repeat(262_144) + "\"}}");

        assertRefused(reply, 413, "DESIGN_DRAFT_TOO_LARGE");
    }

    @Test
    void removalIsSoftAndKeepsTheSlugAndVersions() {
        create(key);
        admin.update("INSERT INTO platform.design_system_version (tenant_id, design_system_id, version, canonical_version, "
                + "reason, label, input, tokens_css, tokens_json, manifest_json) SELECT tenant_id, id, '1.0.0', '1.0.0', "
                + "'PUBLISH', 'L', '{}', '', '{}', '{}' FROM platform.design_system WHERE system_id = ?", key);
        admin.update("UPDATE platform.design_system SET current_version = '1.0.0' WHERE system_id = ?", key);
        admin.update("UPDATE platform.design_system_directory SET published = true WHERE system_id = ?", key);

        assertRefused(call("DELETE", BASE + "/" + key, null), 422, "DESIGN_CONFIRM");
        assertRefused(call("DELETE", BASE + "/" + key + "?confirm=nope", null), 422, "DESIGN_CONFIRM");
        assertThat(call("DELETE", BASE + "/" + key + "?confirm=" + key, null).status()).isEqualTo(204);

        assertThat(call("GET", BASE, null).text()).doesNotContain(key);
        assertRefused(call("GET", BASE + "/" + key + "/draft", null), 404, "DESIGN_NOT_FOUND");
        assertRefused(call("PATCH", BASE + "/" + key, "{\"label\":\"x\"}"), 404, "DESIGN_NOT_FOUND");
        assertThat(admin.queryForObject("SELECT published FROM platform.design_system_directory WHERE system_id = ?",
                Boolean.class, key)).isFalse();
        assertThat(admin.queryForObject("SELECT count(*) FROM platform.design_system_version", Integer.class))
                .isGreaterThanOrEqualTo(1);

        // Creating it again restores it with its published version
        Reply restored = create(key);
        assertThat(restored.status()).as(restored.text()).isEqualTo(201);
        assertThat(restored.body()).containsEntry("currentVersion", "1.0.0");
        assertThat(admin.queryForObject("SELECT published FROM platform.design_system_directory WHERE system_id = ?",
                Boolean.class, key)).isTrue();
    }

    @Test
    void anotherTenantNeitherSeesNorChangesIt() {
        create(key);
        Person second = api.person();
        String other = api.tenantOwnedBy(platformAdmin, second);
        api.call("PUT", "/api/v1/tenants/" + other + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}");

        assertThat(api.call("GET", BASE, second, other, null).text()).doesNotContain(key);
        assertRefused(api.call("PATCH", BASE + "/" + key, second, other, "{\"label\":\"x\"}"), 404, "DESIGN_NOT_FOUND");
        // a member of tenant A naming tenant B is not a member there
        assertThat(api.call("GET", BASE, owner, other, null).status()).isEqualTo(403);
    }
}
