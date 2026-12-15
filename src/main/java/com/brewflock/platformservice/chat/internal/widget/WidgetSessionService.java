package com.brewflock.platformservice.chat.internal.widget;

import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Site;
import com.brewflock.platformservice.chat.internal.Secrets;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import com.brewflock.platformservice.identity.IdentityFacade;
import com.brewflock.platformservice.identity.IdentityPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Customer sessions: who is chatting from a widget site. */
@Service
public class WidgetSessionService {

    /** The token is shown once: only its hash is kept. */
    public record Session(String sessionToken, Instant expiresAt, UUID contactId, boolean authenticated) {
    }

    private final ChatScope scope;
    private final IdentityFacade identity;
    private final JdbcClient jdbc;
    private final Centrifugo centrifugo;
    private final Duration ttl;

    WidgetSessionService(ChatScope scope, IdentityFacade identity, JdbcClient jdbc, Centrifugo centrifugo,
                         @Value("${app.chat.session-ttl:24h}") Duration ttl) {
        this.scope = scope;
        this.identity = identity;
        this.jdbc = jdbc;
        this.centrifugo = centrifugo;
        this.ttl = ttl;
    }

    public Session bootstrap(String widgetKey, String displayName, String presented, String origin, Jwt token) {
        UUID tenantId = Secrets.tenantOf(widgetKey).orElseThrow(ChatError.WIDGET_NOT_AVAILABLE::refuse);
        // In its own transaction, so before the tenant's
        IdentityPrincipal user = token == null ? null : identity.resolve(token);
        return scope.tenant(tenantId, () -> {
            Site site = jdbc.sql("SELECT " + Site.COLUMNS + " FROM platform.chat_widget_site w " + Site.INBOX
                            + " WHERE w.tenant_id = :tenant AND w.public_key = :key")
                    .param("tenant", tenantId).param("key", widgetKey)
                    .query((rs, i) -> Site.of(rs)).optional()
                    .orElseThrow(ChatError.WIDGET_NOT_AVAILABLE::refuse);
            scope.requireUsable(tenantId, site, origin);
            if (user == null && !site.allowAnonymous()) {
                throw ChatError.SIGN_IN_REQUIRED.refuse();
            }
            Optional<UUID> previous = revokePrevious(tenantId, site.id(), presented);
            UUID contact = user != null ? contactOf(tenantId, site.workspaceId(), user)
                    // A signed-in contact is only reached by signing in again, never by rotating its session
                    : previous.filter(id -> anonymous(tenantId, id))
                    .orElseGet(() -> newContact(tenantId, site.workspaceId(), displayName));
            String sessionToken = Secrets.create(tenantId);
            Instant expiresAt = jdbc.sql("INSERT INTO platform.chat_visitor_session "
                            + "(tenant_id, workspace_id, widget_site_id, contact_id, token_hash, expires_at) "
                            + "VALUES (:tenant, :workspace, :site, :contact, :hash, "
                            + "now() + make_interval(secs => :ttl)) RETURNING expires_at")
                    .param("tenant", tenantId).param("workspace", site.workspaceId()).param("site", site.id())
                    .param("contact", contact).param("hash", Secrets.sha256(sessionToken))
                    .param("ttl", (double) ttl.toSeconds())
                    .query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
            return new Session(sessionToken, expiresAt, contact, user != null);
        });
    }

    public void revoke(String sessionToken, String origin) {
        UUID contact = scope.customer(sessionToken, origin, visitor -> {
            jdbc.sql("UPDATE platform.chat_visitor_session SET revoked_at = now() WHERE tenant_id = :tenant "
                            + "AND id = :id")
                    .param("tenant", visitor.tenantId()).param("id", visitor.sessionId()).update();
            return visitor.contactId();
        });
        // Committed by now. Another session of the contact reconnects only with a new token
        centrifugo.disconnect("contact:" + contact);
    }

    // One statement, so of two rotations of the same session only one gets its contact
    private Optional<UUID> revokePrevious(UUID tenantId, UUID siteId, String presented) {
        if (presented == null) {
            return Optional.empty();
        }
        return jdbc.sql("UPDATE platform.chat_visitor_session SET revoked_at = now() WHERE tenant_id = :tenant "
                        + "AND token_hash = :hash AND widget_site_id = :site AND revoked_at IS NULL "
                        + "AND expires_at > now() RETURNING contact_id")
                .param("tenant", tenantId).param("hash", Secrets.sha256(presented)).param("site", siteId)
                .query(UUID.class).optional();
    }

    private boolean anonymous(UUID tenantId, UUID contactId) {
        return jdbc.sql("SELECT platform_user_id IS NULL FROM platform.chat_contact "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", contactId).query(Boolean.class).single();
    }

    // A platform user has one contact per workspace, whatever the site and however many bootstraps race
    private UUID contactOf(UUID tenantId, UUID workspaceId, IdentityPrincipal user) {
        jdbc.sql("INSERT INTO platform.chat_contact (tenant_id, workspace_id, platform_user_id, display_name) "
                        + "VALUES (:tenant, :workspace, :user, :name) ON CONFLICT "
                        + "(tenant_id, workspace_id, platform_user_id) WHERE platform_user_id IS NOT NULL DO NOTHING")
                .param("tenant", tenantId).param("workspace", workspaceId).param("user", user.userId())
                .param("name", user.displayName()).update();
        return jdbc.sql("SELECT id FROM platform.chat_contact WHERE tenant_id = :tenant "
                        + "AND workspace_id = :workspace AND platform_user_id = :user")
                .param("tenant", tenantId).param("workspace", workspaceId).param("user", user.userId())
                .query(UUID.class).single();
    }

    private UUID newContact(UUID tenantId, UUID workspaceId, String displayName) {
        return jdbc.sql("INSERT INTO platform.chat_contact (tenant_id, workspace_id, display_name) "
                        + "VALUES (:tenant, :workspace, :name) RETURNING id")
                .param("tenant", tenantId).param("workspace", workspaceId).param("name", displayName)
                .query(UUID.class).single();
    }
}
