package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Inboxes and widget sites: who may configure which workspace, and what they may put there. */
class ChatSetupIT extends ChatIT {

    @Test
    void configuringIsDecidedPerWorkspace() {
        String second = workspace();
        Person workspaceAdmin = member(workspace, "ADMIN");
        Person agent = member(workspace, "MEMBER");
        String newInbox = "{\"code\":\"sales\",\"name\":\"Sales\"}";

        assertThat(staff("POST", chat(workspace, "/inboxes"), workspaceAdmin, newInbox).status()).isEqualTo(201);
        Reply elsewhere = staff("POST", chat(second, "/inboxes"), workspaceAdmin, newInbox);
        assertThat(elsewhere.status()).isEqualTo(403);
        assertThat(elsewhere.string("code")).isEqualTo("CHAT_FORBIDDEN");
        assertThat(staff("POST", chat(workspace, "/inboxes"), agent, newInbox).string("code"))
                .isEqualTo("CHAT_FORBIDDEN");
        assertThat(staff("GET", chat(workspace, "/widget-sites"), agent, null).status()).isEqualTo(403);
        // An agent may see the inboxes; the tenant's owner configures a workspace they never joined
        assertThat(staff("GET", chat(workspace, "/inboxes"), agent, null).items()).extracting(i -> i.get("code"))
                .containsExactly("main", "sales");
        assertThat(staff("POST", chat(second, "/inboxes"), owner, newInbox).status()).isEqualTo(201);

        Reply unknown = staff("GET", chat(UUID.randomUUID().toString(), "/inboxes"), owner, null);
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.string("code")).isEqualTo("CHAT_NOT_FOUND");
    }

    @Test
    void anInboxCodeIsUniqueInItsWorkspaceAndCreatingIsRepeatable() {
        String body = "{\"code\":\"main\",\"name\":\"Inbox\"}";

        Reply repeated = staff("POST", chat(workspace, "/inboxes"), owner, body);
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.string("id")).isEqualTo(inbox);
        Reply taken = staff("POST", chat(workspace, "/inboxes"), owner, "{\"code\":\"main\",\"name\":\"Other\"}");
        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.string("code")).isEqualTo("CHAT_INBOX_CODE_TAKEN");

        for (String invalid : new String[] {"{\"code\":\"A\",\"name\":\"x\"}", "{\"code\":\"ok\"}",
                "{\"code\":\"ok\",\"name\":\" \"}", "{\"code\":\"ok\",\"name\":\"a\\u0000\"}"}) {
            assertThat(staff("POST", chat(workspace, "/inboxes"), owner, invalid).status()).as(invalid)
                    .isEqualTo(400);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://A.example.com", "https://a.example.com/", "https://*.example.com",
            "a.example.com", "ftp://a.example.com", "https://a.example.com https://b.example.com", "null"})
    void anOriginIsSchemeHostAndPortOnly(String origin) {
        assertThat(staff("POST", chat(workspace, "/widget-sites"), owner, "{\"inboxId\":\"" + inbox
                + "\",\"name\":\"S\",\"allowedOrigins\":[\"" + origin + "\"],\"allowAnonymous\":true}").status())
                .isEqualTo(400);
        assertThat(staff("PATCH", chat(workspace, "/widget-sites/" + site), owner,
                "{\"allowedOrigins\":[\"" + origin + "\"]}").status()).isEqualTo(400);
    }

    @Test
    void sitesAndInboxesChangeOnlyWithinTheirWorkspace() {
        String second = workspace();
        String foreignInbox = inbox(second, "main");

        Reply crossed = staff("POST", chat(workspace, "/widget-sites"), owner, "{\"inboxId\":\"" + foreignInbox
                + "\",\"name\":\"S\",\"allowedOrigins\":[\"http://localhost:3000\"],\"allowAnonymous\":false}");
        assertThat(crossed.status()).isEqualTo(422);
        assertThat(crossed.string("code")).isEqualTo("CHAT_INBOX_NOT_AVAILABLE");
        assertThat(staff("PATCH", chat(workspace, "/inboxes/" + foreignInbox), owner, "{\"name\":\"x\"}").status())
                .isEqualTo(404);
        assertThat(staff("PATCH", chat(second, "/widget-sites/" + site), owner, "{\"enabled\":false}").status())
                .isEqualTo(404);

        Reply changed = staff("PATCH", chat(workspace, "/widget-sites/" + site), owner,
                "{\"name\":\"Renamed\",\"allowedOrigins\":[\"http://localhost:3000\",\"https://[::1]:8443\"]}");
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.text()).contains("\"name\":\"Renamed\"", "http://localhost:3000", "https://[::1]:8443",
                "\"allowAnonymous\":true", "\"enabled\":true", widgetKey);
        assertThat(widgetKey).matches(tenant + "\\.[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(staff("GET", chat(workspace, "/widget-sites"), owner, null).items()).hasSize(1);

        Reply inactive = staff("PATCH", chat(workspace, "/inboxes/" + inbox), owner, "{\"status\":\"INACTIVE\"}");
        assertThat(inactive.string("status")).isEqualTo("INACTIVE");
        assertThat(inactive.string("name")).isEqualTo("Inbox");
        assertThat(staff("POST", chat(workspace, "/widget-sites"), owner, "{\"inboxId\":\"" + inbox
                + "\",\"name\":\"S\",\"allowedOrigins\":[\"" + SHOP + "\"],\"allowAnonymous\":true}").status())
                .isEqualTo(422);
    }
}
