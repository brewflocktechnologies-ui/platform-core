package com.brewflock.platformservice.chat.internal.setup;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Staff;
import com.brewflock.platformservice.chat.internal.Secrets;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** A workspace's inboxes and the widget sites that feed them. */
@Service
public class SetupService {

    private static final String INBOX = "id, workspace_id, code, name, status";
    private static final String SITE = "id, workspace_id, inbox_id, name, public_key, "
            + "array_to_string(allowed_origins, ' ') origins, allow_anonymous, enabled";

    public record Inbox(UUID id, UUID workspaceId, String code, String name, String status) {
    }

    public record WidgetSite(UUID id, UUID workspaceId, UUID inboxId, String name, String publicKey,
                             List<String> allowedOrigins, boolean allowAnonymous, boolean enabled) {
    }

    public record CreatedInbox(Inbox inbox, boolean created) {
    }

    private final ChatScope scope;
    private final JdbcClient jdbc;

    SetupService(ChatScope scope, JdbcClient jdbc) {
        this.scope = scope;
        this.jdbc = jdbc;
    }

    /** Repeating it with the same code and name changes nothing. */
    public CreatedInbox createInbox(Jwt token, UUID tenantId, UUID workspaceId, String code, String name) {
        return configure(token, tenantId, workspaceId, staff -> {
            var created = jdbc.sql("INSERT INTO platform.chat_inbox "
                            + "(tenant_id, workspace_id, code, name, created_by, updated_by) "
                            + "VALUES (:tenant, :workspace, :code, :name, :by, :by) "
                            + "ON CONFLICT (tenant_id, workspace_id, code) DO NOTHING RETURNING " + INBOX)
                    .param("tenant", tenantId).param("workspace", workspaceId).param("code", code)
                    .param("name", name).param("by", staff.userId().toString())
                    .query((rs, i) -> inbox(rs)).optional();
            if (created.isPresent()) {
                return new CreatedInbox(created.get(), true);
            }
            Inbox existing = jdbc.sql("SELECT " + INBOX + " FROM platform.chat_inbox "
                            + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND code = :code")
                    .param("tenant", tenantId).param("workspace", workspaceId).param("code", code)
                    .query((rs, i) -> inbox(rs)).single();
            if (!existing.name().equals(name)) {
                throw ChatError.INBOX_CODE_TAKEN.refuse();
            }
            return new CreatedInbox(existing, false);
        });
    }

    /** A null field stays as it is. */
    public Inbox updateInbox(Jwt token, UUID tenantId, UUID workspaceId, UUID inboxId, String name, String status) {
        return configure(token, tenantId, workspaceId, staff -> jdbc.sql("UPDATE platform.chat_inbox "
                        + "SET name = coalesce(:name, name), status = coalesce(:status, status), updated_by = :by "
                        + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND id = :id RETURNING " + INBOX)
                .param("name", name).param("status", status).param("by", staff.userId().toString())
                .param("tenant", tenantId).param("workspace", workspaceId).param("id", inboxId)
                .query((rs, i) -> inbox(rs)).optional().orElseThrow(ChatError.NOT_FOUND::refuse));
    }

    public List<Inbox> inboxes(Jwt token, UUID tenantId, UUID workspaceId) {
        var readers = Set.of(Permissions.CHAT_AGENT, Permissions.CHAT_CONFIGURE);
        return scope.staff(token, tenantId, workspaceId, readers, staff -> jdbc.sql("SELECT " + INBOX
                        + " FROM platform.chat_inbox WHERE tenant_id = :tenant AND workspace_id = :workspace "
                        + "ORDER BY code")
                .param("tenant", tenantId).param("workspace", workspaceId).query((rs, i) -> inbox(rs)).list());
    }

    public WidgetSite createSite(Jwt token, UUID tenantId, UUID workspaceId, UUID inboxId, String name,
                                 List<String> allowedOrigins, boolean allowAnonymous) {
        return configure(token, tenantId, workspaceId, staff -> {
            jdbc.sql("SELECT id FROM platform.chat_inbox WHERE tenant_id = :tenant "
                            + "AND workspace_id = :workspace AND id = :id AND status = 'ACTIVE'")
                    .param("tenant", tenantId).param("workspace", workspaceId).param("id", inboxId)
                    .query(UUID.class).optional().orElseThrow(ChatError.INBOX_NOT_AVAILABLE::refuse);
            // Origins hold no spaces (validated), so they travel as one string
            return jdbc.sql("INSERT INTO platform.chat_widget_site (tenant_id, workspace_id, inbox_id, name, "
                            + "public_key, allowed_origins, allow_anonymous, created_by, updated_by) "
                            + "VALUES (:tenant, :workspace, :inbox, :name, :key, string_to_array(:origins, ' '), "
                            + ":anonymous, :by, :by) RETURNING " + SITE)
                    .param("tenant", tenantId).param("workspace", workspaceId).param("inbox", inboxId)
                    .param("name", name).param("key", Secrets.widgetKey(tenantId))
                    .param("origins", String.join(" ", allowedOrigins)).param("anonymous", allowAnonymous)
                    .param("by", staff.userId().toString()).query((rs, i) -> site(rs)).single();
        });
    }

    public List<WidgetSite> sites(Jwt token, UUID tenantId, UUID workspaceId) {
        return configure(token, tenantId, workspaceId, staff -> jdbc.sql("SELECT " + SITE
                        + " FROM platform.chat_widget_site WHERE tenant_id = :tenant AND workspace_id = :workspace "
                        + "ORDER BY created_at, id")
                .param("tenant", tenantId).param("workspace", workspaceId).query((rs, i) -> site(rs)).list());
    }

    /** A null field stays as it is. */
    public WidgetSite updateSite(Jwt token, UUID tenantId, UUID workspaceId, UUID siteId, String name,
                                 List<String> allowedOrigins, Boolean allowAnonymous, Boolean enabled) {
        return configure(token, tenantId, workspaceId, staff -> jdbc.sql("UPDATE platform.chat_widget_site "
                        + "SET name = coalesce(:name, name), "
                        + "allowed_origins = coalesce(string_to_array(:origins, ' '), allowed_origins), "
                        + "allow_anonymous = coalesce(:anonymous, allow_anonymous), "
                        + "enabled = coalesce(:enabled, enabled), updated_by = :by "
                        + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND id = :id RETURNING " + SITE)
                .param("name", name)
                .param("origins", allowedOrigins == null ? null : String.join(" ", allowedOrigins))
                .param("anonymous", allowAnonymous).param("enabled", enabled)
                .param("by", staff.userId().toString()).param("tenant", tenantId).param("workspace", workspaceId)
                .param("id", siteId)
                .query((rs, i) -> site(rs)).optional().orElseThrow(ChatError.NOT_FOUND::refuse));
    }

    private <T> T configure(Jwt token, UUID tenantId, UUID workspaceId, Function<Staff, T> work) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_CONFIGURE), work);
    }

    private static Inbox inbox(ResultSet rs) throws SQLException {
        return new Inbox(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getString("code"), rs.getString("name"), rs.getString("status"));
    }

    private static WidgetSite site(ResultSet rs) throws SQLException {
        return new WidgetSite(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getObject("inbox_id", UUID.class), rs.getString("name"), rs.getString("public_key"),
                Arrays.asList(rs.getString("origins").split(" ")), rs.getBoolean("allow_anonymous"),
                rs.getBoolean("enabled"));
    }
}
