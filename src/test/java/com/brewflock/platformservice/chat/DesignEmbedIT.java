package com.brewflock.platformservice.chat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The design studio's widget settings and the two public embed reads. They live here because the frame-ancestors
 * answer comes from the tenant's chat widget sites, which this base class sets up.
 */
class DesignEmbedIT extends ChatIT {

    private static final String PUBLIC = "/api/v1/public/embed";

    private String key;
    private String variant;

    @BeforeEach
    void publishedSystems() {
        key = admin().queryForObject("SELECT tenant_key FROM platform.tenant WHERE id = ?::uuid", String.class, tenant);
        variant = key + "--dark";
        assertThat(api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", platformAdmin, null,
                "{\"plan\":\"PROFESSIONAL\",\"status\":\"ACTIVE\"}").status()).isEqualTo(200);
        for (String system : new String[] {key, variant}) {
            assertThat(staff("POST", "/api/v1/design-systems", owner, "{\"systemId\":\"" + system + "\"}").status())
                    .isEqualTo(201);
            Reply published = staff("POST", "/api/v1/design-systems/" + system + "/versions", owner,
                    "{\"version\":\"1.0.0\",\"canonicalVersion\":\"1.0.0\",\"reason\":\"PUBLISH\",\"label\":\"L\","
                            + "\"input\":{},\"tokensCss\":\"\",\"tokensJson\":\"{}\",\"manifestJson\":\"{}\"}");
            assertThat(published.status()).as(published.text()).isEqualTo(201);
        }
    }

    private org.springframework.jdbc.core.JdbcTemplate admin() {
        return com.brewflock.platformservice.PlatformDatabase.start().admin();
    }

    private Reply widget(String method, String system, String body) {
        return staff(method, "/api/v1/design-systems/" + system + "/widget", owner, body);
    }

    private static String attributes(String... pairs) {
        var json = new StringBuilder("{\"attributes\":{");
        for (int i = 0; i < pairs.length; i += 2) {
            json.append(i == 0 ? "" : ",").append('"').append(pairs[i]).append("\":\"").append(pairs[i + 1]).append('"');
        }
        return json.append("}}").toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> attributesOf(Reply reply) {
        return (Map<String, Object>) reply.body().get("attributes");
    }

    @Test
    void aVariantFollowsTheDefaultUntilItIsSavedOnItsOwn() {
        Reply fresh = widget("GET", key, null);
        assertThat(fresh.status()).as(fresh.text()).isEqualTo(200);
        assertThat(fresh.body()).containsEntry("saved", false).containsEntry("own", true);
        assertThat(attributesOf(fresh)).isEmpty();

        Reply saved = widget("PUT", key, attributes("data-launcher-icon", "chat", "data-agent-name", "Vera"));
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        assertThat(saved.body()).containsEntry("saved", true);
        assertThat(attributesOf(saved)).containsEntry("data-agent-name", "Vera").hasSize(2);

        Reply inherited = widget("GET", variant, null);
        assertThat(inherited.body()).containsEntry("own", false);
        assertThat(attributesOf(inherited)).containsEntry("data-agent-name", "Vera");

        Reply own = widget("PUT", variant, attributes());
        assertThat(own.body()).containsEntry("own", true);
        assertThat(attributesOf(own)).as("saved empty: no longer following").isEmpty();

        assertThat(widget("DELETE", variant, null).status()).isEqualTo(204);
        assertThat(widget("GET", variant, null).body()).containsEntry("own", false);
        assertThat(attributesOf(widget("GET", variant, null))).containsEntry("data-agent-name", "Vera");

        assertThat(widget("DELETE", key, null).status()).isEqualTo(204);
        Reply reset = widget("GET", key, null);
        assertThat(reset.body()).containsEntry("saved", true);
        assertThat(attributesOf(reset)).isEmpty();
        assertThat(widget("GET", key + "--nope", null).status()).isEqualTo(404);
    }

    @Test
    void onlyStructurallyValidAttributesAreAccepted() {
        for (String invalid : new String[] {attributes("launcher", "x"), attributes("data-widget-key", "x"),
                attributes("data-system", "x"), attributes("DATA-x", "x"), attributes("data-a", "x".repeat(2049)),
                attributes("data-a", "a\\u0000b")}) {
            Reply refused = widget("PUT", key, invalid);
            assertThat(refused.status()).as(invalid.substring(0, Math.min(60, invalid.length()))).isEqualTo(422);
            assertThat(refused.string("code")).isEqualTo("DESIGN_WIDGET_INVALID");
        }
        var many = new StringBuilder("{\"attributes\":{");
        for (int i = 0; i < 151; i++) {
            many.append(i == 0 ? "" : ",").append("\"data-a").append(i).append("\":\"x\"");
        }
        assertThat(widget("PUT", key, many.append("}}").toString()).status()).isEqualTo(422);
        assertThat(widget("PUT", key, "{}").status()).isEqualTo(400);
        assertThat(widget("GET", key, null).body()).containsEntry("saved", false);
    }

    @Test
    void thePublicConfigKeepsTheThreeAnswers() {
        Reply never = send("GET", PUBLIC + "/config?system=" + key, null);
        assertThat(never.status()).as(never.text()).isEqualTo(200);
        assertThat(never.text()).isEqualTo("{\"attributes\":null}");
        assertThat(never.headers().firstValue("Cache-Control")).contains("max-age=60, public, stale-while-revalidate=600");
        assertThat(never.headers().firstValue("ETag")).isPresent();

        widget("PUT", key, attributes());
        assertThat(send("GET", PUBLIC + "/config?system=" + key, null).text()).isEqualTo("{\"attributes\":{}}");

        widget("PUT", key, attributes("data-agent-name", "Vera"));
        Reply saved = send("GET", PUBLIC + "/config?system=" + key, null, "Origin", "https://x.example");
        assertThat(saved.text()).isEqualTo("{\"attributes\":{\"data-agent-name\":\"Vera\"}}");
        assertThat(saved.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
        assertThat(send("GET", PUBLIC + "/config?system=" + variant, null).text()).as("inherited").isEqualTo(saved.text());

        String etag = saved.headers().firstValue("ETag").orElseThrow();
        assertThat(send("GET", PUBLIC + "/config?system=" + key, null, "If-None-Match", etag).status()).isEqualTo(304);
        widget("PUT", key, attributes("data-agent-name", "Eve"));
        Reply changed = send("GET", PUBLIC + "/config?system=" + key, null, "If-None-Match", etag);
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.headers().firstValue("ETag")).isPresent().isNotEqualTo(java.util.Optional.of(etag));

        assertThat(send("GET", PUBLIC + "/config?system=nope", null).status()).isEqualTo(404);
        assertThat(send("GET", PUBLIC + "/config", null).status()).isEqualTo(404);
        assertThat(send("GET", PUBLIC + "/config?system=Bad_Id", null).status()).isEqualTo(404);
    }

    @Test
    void theFrameAncestorsAreTheOriginsOfTheEnabledWidgetSites() {
        Reply answer = send("GET", PUBLIC + "/frame-ancestors?system=" + key, null);
        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.text()).isEqualTo("{\"frameAncestors\":\"" + SHOP + "\"}");
        assertThat(answer.headers().firstValue("Cache-Control")).contains("max-age=30, public");

        admin().update("UPDATE platform.chat_widget_site SET allowed_origins = ARRAY[?, ?, ?] WHERE tenant_id = ?::uuid",
                "https://b.example.com", "https://a.example.com; script-src *", "http://localhost:3000", tenant);
        assertThat(send("GET", PUBLIC + "/frame-ancestors?system=" + variant, null).text())
                .as("a value that could add a directive is dropped, the rest is sorted")
                .isEqualTo("{\"frameAncestors\":\"http://localhost:3000 https://b.example.com\"}");

        admin().update("UPDATE platform.chat_widget_site SET enabled = false WHERE tenant_id = ?::uuid", tenant);
        assertThat(send("GET", PUBLIC + "/frame-ancestors?system=" + key, null).text())
                .isEqualTo("{\"frameAncestors\":\"'none'\"}");
        assertThat(send("GET", PUBLIC + "/frame-ancestors?system=nope", null).text())
                .isEqualTo("{\"frameAncestors\":\"'none'\"}");
        assertThat(send("GET", PUBLIC + "/frame-ancestors", null).text()).isEqualTo("{\"frameAncestors\":\"'none'\"}");
    }
}
