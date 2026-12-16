package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.authorization.AuthorizationService;
import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.entitlement.Capability;
import com.brewflock.platformservice.feature.TenantCapabilities;
import com.brewflock.platformservice.tenancy.TenantAccess;
import com.brewflock.platformservice.tenancy.TenantWork;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The two ways into chat, staff and customer. Each runs the access checks of the contract and then the work,
 * in one tenant transaction, again from the start if a lock could not be taken.
 */
@Component
public class ChatScope {

    private static final int ATTEMPTS = 3;

    /** A member of the tenant and what they may do in the workspace of the path. */
    public record Staff(UUID tenantId, UUID userId, UUID workspaceId, Set<String> permissions) {
        public boolean may(String permission) {
            return permissions.contains(permission);
        }
    }

    /** A customer with a valid session: everything comes from the database, nothing from the request. */
    public record Visitor(UUID tenantId, UUID sessionId, UUID workspaceId, UUID contactId, UUID inboxId) {
    }

    /** A widget site and the state of what it points at. */
    public record Site(UUID id, UUID workspaceId, UUID inboxId, boolean enabled, boolean inboxActive,
                       boolean allowAnonymous, List<String> allowedOrigins) {

        /** What {@link #of} reads, from widget site {@code w} joined by {@link #INBOX}. */
        public static final String COLUMNS = "w.id site_id, w.workspace_id, w.inbox_id, w.enabled, "
                + "i.status = 'ACTIVE' inbox_active, w.allow_anonymous, "
                + "array_to_string(w.allowed_origins, ' ') origins";
        public static final String INBOX = "JOIN platform.chat_inbox i "
                + "ON i.tenant_id = w.tenant_id AND i.id = w.inbox_id";

        public static Site of(ResultSet rs) throws SQLException {
            return new Site(rs.getObject("site_id", UUID.class), rs.getObject("workspace_id", UUID.class),
                    rs.getObject("inbox_id", UUID.class), rs.getBoolean("enabled"), rs.getBoolean("inbox_active"),
                    rs.getBoolean("allow_anonymous"), Arrays.asList(rs.getString("origins").split(" ")));
        }
    }

    private record Session(UUID id, UUID contactId, Site site) {
    }

    private final TenantAccess tenants;
    private final TenantWork tenantWork;
    private final TenantCapabilities capabilities;
    private final AuthorizationService authorization;
    private final JdbcClient jdbc;

    ChatScope(TenantAccess tenants, TenantWork tenantWork, TenantCapabilities capabilities,
              AuthorizationService authorization, JdbcClient jdbc) {
        this.tenants = tenants;
        this.tenantWork = tenantWork;
        this.capabilities = capabilities;
        this.authorization = authorization;
        this.jdbc = jdbc;
    }

    /** An active member, chat enabled, and at least one of the permissions on the workspace. */
    public <T> T staff(Jwt token, UUID tenantId, UUID workspaceId, Set<String> anyOf, Function<Staff, T> work) {
        return retrying(() -> tenants.read(token, tenantId, Permissions.TENANT_READ, context -> {
            requireChat(tenantId);
            // Handling chats takes explicit membership of the workspace; configuring it also reaches from above
            var permissions = new HashSet<>(authorization.insideWorkspace(context.userId(), tenantId, workspaceId));
            if (authorization.onWorkspace(context.userId(), tenantId, workspaceId)
                    .contains(Permissions.CHAT_CONFIGURE)) {
                permissions.add(Permissions.CHAT_CONFIGURE);
            }
            if (Collections.disjoint(permissions, anyOf)) {
                throw authorization.workspaceExists(tenantId, workspaceId)
                        ? ChatError.FORBIDDEN.refuse() : ChatError.NOT_FOUND.refuse();
            }
            return work.apply(new Staff(tenantId, context.userId(), workspaceId, Set.copyOf(permissions)));
        }));
    }

    /** An active member with chat enabled, for the caller's own routes, which name no workspace. */
    public <T> T agent(Jwt token, UUID tenantId, Function<UUID, T> work) {
        return retrying(() -> tenants.read(token, tenantId, Permissions.TENANT_READ, context -> {
            requireChat(tenantId);
            return work.apply(context.userId());
        }));
    }

    /** Whether this user may handle the workspace's chats now. In the tenant's transaction. */
    public boolean handles(UUID tenantId, UUID userId, UUID workspaceId) {
        return authorization.insideWorkspace(userId, tenantId, workspaceId).contains(Permissions.CHAT_AGENT);
    }

    /** Whether this user supervises the workspace's chats now. In the tenant's transaction. */
    public boolean supervises(UUID tenantId, UUID userId, UUID workspaceId) {
        return authorization.insideWorkspace(userId, tenantId, workspaceId).contains(Permissions.CHAT_SUPERVISE);
    }

    /** Whether the tenant is active and has chat, for workers. In the tenant's transaction. */
    public boolean chatAvailable(UUID tenantId) {
        return tenantWork.active() && capabilities.allows(tenantId, Capability.HUMAN_CHAT);
    }

    /** A valid session of a usable widget site, from one of its origins. */
    public <T> T customer(String sessionToken, String origin, Function<Visitor, T> work) {
        UUID tenantId = Secrets.tenantOf(sessionToken).orElseThrow(ChatError.SESSION_INVALID::refuse);
        return tenant(tenantId, () -> {
            Session session = jdbc.sql("SELECT s.id session_id, s.contact_id, " + Site.COLUMNS
                            + " FROM platform.chat_visitor_session s JOIN platform.chat_widget_site w "
                            + "ON w.tenant_id = s.tenant_id AND w.id = s.widget_site_id " + Site.INBOX
                            + " WHERE s.tenant_id = :tenant AND s.token_hash = :hash AND s.revoked_at IS NULL "
                            + "AND s.expires_at > now()")
                    .param("tenant", tenantId).param("hash", Secrets.sha256(sessionToken))
                    .query((rs, i) -> new Session(rs.getObject("session_id", UUID.class),
                            rs.getObject("contact_id", UUID.class), Site.of(rs)))
                    .optional().orElseThrow(ChatError.SESSION_INVALID::refuse);
            requireUsable(tenantId, session.site(), origin);
            jdbc.sql("UPDATE platform.chat_visitor_session SET last_seen_at = now() WHERE tenant_id = :tenant "
                            + "AND id = :id AND last_seen_at < now() - interval '1 minute'")
                    .param("tenant", tenantId).param("id", session.id()).update();
            return work.apply(new Visitor(tenantId, session.id(), session.site().workspaceId(),
                    session.contactId(), session.site().inboxId()));
        });
    }

    /** For a caller whose credential names the tenant and is looked up by {@code work} itself. */
    public <T> T tenant(UUID tenantId, Supplier<T> work) {
        return retrying(() -> tenantWork.run(tenantId, work));
    }

    /** The checks on a widget site, in the contract's order. */
    public void requireUsable(UUID tenantId, Site site, String origin) {
        requireAvailable(tenantId, site);
        if (origin == null || !site.allowedOrigins().contains(origin)) {
            throw ChatError.ORIGIN_NOT_ALLOWED.refuse();
        }
    }

    /** {@link #requireUsable} without the origin, for what is not secret. */
    public void requireAvailable(UUID tenantId, Site site) {
        if (!site.enabled() || !site.inboxActive() || !authorization.workspaceOpen(tenantId, site.workspaceId())
                || !tenantWork.active()) {
            throw ChatError.WIDGET_NOT_AVAILABLE.refuse();
        }
        requireChat(tenantId);
    }

    private void requireChat(UUID tenantId) {
        if (!capabilities.allows(tenantId, Capability.HUMAN_CHAT)) {
            throw ChatError.NOT_ENABLED.refuse();
        }
    }

    // The whole transaction again: what it had read is stale. Refusals are never retried
    private static <T> T retrying(Supplier<T> transaction) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.get();
            } catch (PessimisticLockingFailureException e) {
                if (attempt == ATTEMPTS) {
                    throw ChatError.BUSY.refuse();
                }
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextInt(10, 50) * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
