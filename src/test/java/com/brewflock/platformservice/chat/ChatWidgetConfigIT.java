package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** A widget site's look and feel: staff save it, anyone holding the widget key reads it. */
class ChatWidgetConfigIT extends ChatIT {

    private static final String CONFIG = "{\"attributes\":{\"data-brand\":\"Acme\",\"data-accent\":\"#ff0000\"}}";
    private static final Map<String, String> SAVED = Map.of("data-brand", "Acme", "data-accent", "#ff0000");

    private String path(String inWorkspace, String siteId) {
        return chat(inWorkspace, "/widget-sites/" + siteId + "/config");
    }

    private Reply save(String body) {
        return staff("PUT", path(workspace, site), owner, body);
    }

    private Reply published(String key) {
        return send("GET", WIDGET + "/config?key=" + key, null);
    }

    private void assertNotAvailable(String key) {
        Reply reply = published(key);
        assertThat(reply.status()).as(reply.text()).isEqualTo(404);
        assertThat(reply.string("code")).isEqualTo("CHAT_WIDGET_NOT_AVAILABLE");
    }

    @Test
    void publicConfigIsNullBeforeAnythingIsSaved() {
        Reply reply = published(widgetKey);

        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.text()).isEqualTo("{\"attributes\":null}");
        Reply staffView = staff("GET", path(workspace, site), owner, null);
        assertThat(staffView.status()).as(staffView.text()).isEqualTo(200);
        assertThat(staffView.body()).containsEntry("attributes", null).containsEntry("updatedAt", null);
    }

    @Test
    void savedConfigIsServedByKey() {
        Reply saved = save(CONFIG);
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        assertThat(saved.body()).containsEntry("attributes", SAVED).containsKey("updatedAt");
        assertThat(staff("GET", path(workspace, site), owner, null).body()).isEqualTo(saved.body());

        // From any page: no Origin check, any origin may read it
        Reply reply = send("GET", WIDGET + "/config?key=" + widgetKey, null, "Origin", "https://example.test");
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.body()).containsExactly(Map.entry("attributes", SAVED));
        assertThat(reply.headers().allValues("Cache-Control")).containsExactly("public, max-age=60");
        assertThat(reply.headers().firstValue("Pragma")).isEmpty();
        assertThat(reply.headers().firstValue("Expires")).isEmpty();
        assertThat(reply.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
    }

    @Test
    void secondPutReplacesTheFirst() {
        save(CONFIG);

        assertThat(save("{\"attributes\":{\"data-title\":\"Hi\"}}").status()).isEqualTo(200);

        assertThat(published(widgetKey).body()).containsEntry("attributes", Map.of("data-title", "Hi"));
        assertThat(count("SELECT count(*) FROM platform.chat_widget_config WHERE widget_site_id = ?::uuid", site))
                .isEqualTo(1);
    }

    @Test
    void disabledSiteIs404() {
        save(CONFIG);
        staff("PATCH", chat(workspace, "/widget-sites/" + site), owner, "{\"enabled\":false}");

        assertNotAvailable(widgetKey);
    }

    @Test
    void inactiveInboxIs404() {
        save(CONFIG);
        staff("PATCH", chat(workspace, "/inboxes/" + inbox), owner, "{\"status\":\"INACTIVE\"}");

        assertNotAvailable(widgetKey);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "nonsense", "00000000-0000-0000-0000-000000000000.x"})
    void malformedKeyIs404(String key) {
        assertNotAvailable(key);
    }

    @Test
    void keyOfAnotherTenantNeverReturnsThisTenantsConfig() {
        save(CONFIG);
        String firstKey = widgetKey;
        aWorkspaceWithAWidget();

        assertThat(published(widgetKey).body()).containsEntry("attributes", null);
        assertNotAvailable(tenant + firstKey.substring(firstKey.indexOf('.')));
        save("{\"attributes\":{\"data-brand\":\"Other\"}}");
        assertThat(published(firstKey).body()).containsEntry("attributes", SAVED);
    }

    @Test
    void agentWithoutConfigureIs403() {
        Person agent = member(workspace, "MEMBER");

        for (Reply reply : new Reply[] {staff("PUT", path(workspace, site), agent, CONFIG),
                staff("GET", path(workspace, site), agent, null)}) {
            assertThat(reply.status()).as(reply.text()).isEqualTo(403);
            assertThat(reply.string("code")).isEqualTo("CHAT_FORBIDDEN");
        }
        assertThat(published(widgetKey).body()).containsEntry("attributes", null);
    }

    @Test
    void siteOfAnotherWorkspaceIs404() {
        String second = workspace();

        for (Reply reply : new Reply[] {staff("PUT", path(second, site), owner, CONFIG),
                staff("GET", path(second, site), owner, null),
                staff("PUT", path(workspace, UUID.randomUUID().toString()), owner, CONFIG)}) {
            assertThat(reply.status()).as(reply.text()).isEqualTo(404);
            assertThat(reply.string("code")).isEqualTo("CHAT_NOT_FOUND");
        }
        assertThat(published(widgetKey).body()).containsEntry("attributes", null);
    }

    static Stream<String> refused() {
        return Stream.of(
                "{}",
                "{\"attributes\":null}",
                "{\"attributes\":[]}",
                one("brand", "\"x\""),
                one("data-", "\"x\""),
                one("data-Brand", "\"x\""),
                one("data-a_b", "\"x\""),
                one("data-" + "a".repeat(61), "\"x\""),
                one("data-widget-key", "\"x\""),
                one("data-api", "\"x\""),
                one("data-system", "\"x\""),
                one("data-mode", "\"x\""),
                one("data-dir", "\"x\""),
                one("data-brand", "5"),
                one("data-brand", "true"),
                one("data-brand", "null"),
                one("data-brand", "{}"),
                one("data-brand", "\"a\\u0000\""),
                one("data-brand", "\"a\\ud800\""),
                one("data-brand", "\"" + "a".repeat(2049) + "\""),
                many(151, "x"),
                many(9, "a".repeat(2000)));
    }

    @ParameterizedTest
    @MethodSource("refused")
    void anythingElseThanDataAttributesIs400(String body) {
        Reply reply = save(body);

        assertThat(reply.status()).as(reply.text()).isEqualTo(400);
        assertThat(published(widgetKey).body()).containsEntry("attributes", null);
    }

    static Stream<String> accepted() {
        return Stream.of(
                "{\"attributes\":{}}",
                one("data-" + "a".repeat(60), "\"" + "a".repeat(2048) + "\""),
                many(150, "x"),
                many(8, "a".repeat(2000)));
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void theLimitsThemselvesAreAccepted(String body) {
        Reply reply = save(body);

        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
    }

    private static String one(String name, String json) {
        return "{\"attributes\":{\"" + name + "\":" + json + "}}";
    }

    private static String many(int entries, String value) {
        return IntStream.range(0, entries).mapToObj(i -> "\"data-n" + i + "\":\"" + value + "\"")
                .collect(Collectors.joining(",", "{\"attributes\":{", "}}"));
    }
}
