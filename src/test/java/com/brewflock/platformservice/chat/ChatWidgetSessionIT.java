package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Bootstrap and sessions of anonymous visitors and signed-in users, and the widget routes' own HTTP rules. */
class ChatWidgetSessionIT extends ChatIT {

    @Test
    void anAnonymousVisitorGetsASessionAndKeepsTheContactWhenItRotates() {
        Reply first = bootstrap(widgetKey, null, null);

        assertThat(first.status()).as(first.text()).isEqualTo(201);
        assertThat(first.string("authenticated")).isEqualTo("false");
        assertThat(first.string("expiresAt")).endsWith("Z");
        String session = first.string("sessionToken");
        assertThat(session).startsWith(tenant + ".").hasSize(tenant.length() + 44);
        // Only the hash is kept
        assertThat(count("SELECT count(*) FROM platform.chat_visitor_session WHERE tenant_id = ?::uuid "
                + "AND token_hash = sha256(convert_to(?, 'UTF8'))", tenant, session)).isEqualTo(1);

        Reply rotated = bootstrap(widgetKey, session, null);
        assertThat(rotated.string("contactId")).isEqualTo(first.string("contactId"));
        assertThat(rotated.string("sessionToken")).isNotEqualTo(session);
        assertRefused(widget("GET", "/conversations", session, null), 401, "CHAT_SESSION_INVALID");
        assertThat(widget("GET", "/conversations", rotated.string("sessionToken"), null).status()).isEqualTo(200);
        // A spent token buys nothing
        assertThat(bootstrap(widgetKey, session, null).string("contactId")).isNotEqualTo(first.string("contactId"));
    }

    @Test
    void aSignedInUserIsTheSameContactEveryTimeAndOnlyBySigningIn() {
        Person customer = api.person();

        var contacts = together(8, i -> bootstrap(widgetKey, null, customer).string("contactId"));

        assertThat(contacts).containsOnly(contacts.getFirst());
        Reply signedIn = bootstrap(widgetKey, visitor(), customer);
        assertThat(signedIn.string("authenticated")).isEqualTo("true");
        assertThat(signedIn.string("contactId")).isEqualTo(contacts.getFirst());
        // Without the Keycloak token its session does not carry the contact on
        Reply without = bootstrap(widgetKey, signedIn.string("sessionToken"), null);
        assertThat(without.string("contactId")).isNotEqualTo(contacts.getFirst());
        assertThat(without.string("authenticated")).isEqualTo("false");
        // A customer is not a member
        assertThat(count("SELECT count(*) FROM platform.tenant_membership WHERE user_id = ?::uuid",
                customer.userId())).isZero();
    }

    @Test
    void anInvalidKeycloakTokenIsRefused() {
        Reply reply = send("POST", WIDGET + "/bootstrap", "{\"widgetKey\":\"" + widgetKey + "\"}",
                "Origin", SHOP, "Authorization", "Bearer not-a-token");

        assertThat(reply.status()).isEqualTo(401);
    }

    @Test
    void aForgedTenantPrefixFindsNothing() {
        String session = visitor();
        String otherTenant = api.tenantOwnedBy(platformAdmin, api.person());

        assertRefused(bootstrap(otherTenant + widgetKey.substring(36), null, null), 404,
                "CHAT_WIDGET_NOT_AVAILABLE");
        assertRefused(bootstrap(UUID.randomUUID() + widgetKey.substring(36), null, null), 404,
                "CHAT_WIDGET_NOT_AVAILABLE");
        assertRefused(bootstrap("nonsense", null, null), 404, "CHAT_WIDGET_NOT_AVAILABLE");
        assertRefused(widget("GET", "/conversations", otherTenant + session.substring(36), null), 401,
                "CHAT_SESSION_INVALID");
        assertRefused(widget("GET", "/conversations", "nonsense", null), 401, "CHAT_SESSION_INVALID");
        assertRefused(widget("GET", "/conversations", null, null), 401, "CHAT_SESSION_INVALID");
    }

    @Test
    void anythingUnusableClosesTheWidgetForNewAndRunningSessions() {
        String session = visitor();
        for (String[] change : new String[][] {
                {"platform.chat_widget_site", "enabled = false", "enabled = true", "tenant_id"},
                {"platform.chat_inbox", "status = 'INACTIVE'", "status = 'ACTIVE'", "tenant_id"},
                {"platform.workspace", "status = 'SUSPENDED'", "status = 'ACTIVE'", "tenant_id"},
                {"platform.organization", "status = 'SUSPENDED'", "status = 'ACTIVE'", "tenant_id"},
                {"platform.tenant", "status = 'SUSPENDED'", "status = 'ACTIVE'", "id"}}) {
            String update = "UPDATE " + change[0] + " SET %s WHERE " + change[3] + " = ?::uuid";
            assertThat(admin.update(update.formatted(change[1]), tenant)).isEqualTo(1);

            assertRefused(bootstrap(widgetKey, null, null), 404, "CHAT_WIDGET_NOT_AVAILABLE");
            assertRefused(widget("GET", "/conversations", session, null), 404, "CHAT_WIDGET_NOT_AVAILABLE");

            admin.update(update.formatted(change[2]), tenant);
        }
        assertThat(widget("GET", "/conversations", session, null).status()).isEqualTo(200);
    }

    @Test
    void aSiteWithoutAnonymousChatNeedsASignIn() {
        String key = site(workspace, inbox, false).string("publicKey");

        assertRefused(bootstrap(key, null, null), 401, "CHAT_SIGN_IN_REQUIRED");
        assertThat(bootstrap(key, null, api.person()).status()).isEqualTo(201);
    }

    @Test
    void anExpiredOrRevokedSessionIsRefused() {
        String expired = visitor();
        admin.update("UPDATE platform.chat_visitor_session SET expires_at = now() - interval '1 second' "
                + "WHERE tenant_id = ?::uuid", tenant);
        assertRefused(widget("GET", "/conversations", expired, null), 401, "CHAT_SESSION_INVALID");

        String revoked = visitor();
        assertThat(widget("POST", "/session/revoke", revoked, null).status()).isEqualTo(204);
        assertRefused(widget("GET", "/conversations", revoked, null), 401, "CHAT_SESSION_INVALID");
    }

    @Test
    void aSessionWorksOnlyFromTheSitesOriginsAndNeedsNoCookie() {
        String session = visitor();

        for (String origin : new String[] {null, "https://evil.example.com", SHOP + ".evil.com", "null"}) {
            assertRefused(send("GET", WIDGET + "/conversations", null, "Origin", origin, "X-Chat-Session", session),
                    403, "CHAT_ORIGIN_NOT_ALLOWED");
            assertRefused(send("POST", WIDGET + "/bootstrap", "{\"widgetKey\":\"" + widgetKey + "\"}",
                    "Origin", origin), 403, "CHAT_ORIGIN_NOT_ALLOWED");
        }
        // A write with no CSRF token succeeds, and no cookie is ever set
        Reply write = bootstrap(widgetKey, null, null);
        assertThat(write.status()).isEqualTo(201);
        assertThat(write.headers().allValues("set-cookie")).isEmpty();
        assertThat(write.headers().firstValue("access-control-allow-origin")).contains("*");
        assertThat(write.headers().firstValue("access-control-allow-credentials")).isEmpty();
    }

    private static void assertRefused(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.string("code")).isEqualTo(code);
    }
}
