package com.brewflock.platformservice.chat.internal.widget;

import com.brewflock.platformservice.authorization.Permissions;
import com.brewflock.platformservice.chat.internal.ChatError;
import com.brewflock.platformservice.chat.internal.ChatScope;
import com.brewflock.platformservice.chat.internal.ChatScope.Site;
import com.brewflock.platformservice.chat.internal.Secrets;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A widget site's look and feel: its {@code data-*} attributes. Null until staff save some. */
@Service
public class WidgetConfigService {

    public record WidgetConfig(Map<String, String> attributes) {
    }

    public record SavedConfig(Map<String, String> attributes, Instant updatedAt) {
    }

    private final ChatScope scope;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    WidgetConfigService(ChatScope scope, JdbcClient jdbc, JsonMapper json) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.json = json;
    }

    /** For whoever holds the widget key, from any origin. */
    public WidgetConfig published(String widgetKey) {
        UUID tenantId = Secrets.tenantOf(widgetKey).orElseThrow(ChatError.WIDGET_NOT_AVAILABLE::refuse);
        record Found(Site site, WidgetConfig config) {
        }
        return scope.tenant(tenantId, () -> {
            Found found = jdbc.sql("SELECT " + Site.COLUMNS + ", c.settings::text settings "
                            + "FROM platform.chat_widget_site w " + Site.INBOX
                            + " LEFT JOIN platform.chat_widget_config c "
                            + "ON c.tenant_id = w.tenant_id AND c.widget_site_id = w.id "
                            + "WHERE w.tenant_id = :tenant AND w.public_key = :key")
                    .param("tenant", tenantId).param("key", widgetKey)
                    .query((rs, i) -> new Found(Site.of(rs), new WidgetConfig(attributes(rs)))).optional()
                    .orElseThrow(ChatError.WIDGET_NOT_AVAILABLE::refuse);
            scope.requireAvailable(tenantId, found.site());
            return found.config();
        });
    }

    public SavedConfig saved(Jwt token, UUID tenantId, UUID workspaceId, UUID siteId) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_CONFIGURE), staff -> jdbc.sql(
                        "SELECT c.settings::text settings, c.updated_at FROM platform.chat_widget_site w "
                                + "LEFT JOIN platform.chat_widget_config c "
                                + "ON c.tenant_id = w.tenant_id AND c.widget_site_id = w.id "
                                + "WHERE w.tenant_id = :tenant AND w.workspace_id = :workspace AND w.id = :site")
                .param("tenant", tenantId).param("workspace", workspaceId).param("site", siteId)
                .query((rs, i) -> savedConfig(rs)).optional().orElseThrow(ChatError.NOT_FOUND::refuse));
    }

    /** Replaces what was saved. Selecting from the site writes nothing for one of another workspace. */
    public SavedConfig save(Jwt token, UUID tenantId, UUID workspaceId, UUID siteId,
                            Map<String, String> attributes) {
        return scope.staff(token, tenantId, workspaceId, Set.of(Permissions.CHAT_CONFIGURE), staff -> jdbc.sql(
                        "INSERT INTO platform.chat_widget_config "
                                + "(tenant_id, workspace_id, widget_site_id, settings, created_by, updated_by) "
                                + "SELECT tenant_id, workspace_id, id, CAST(:settings AS jsonb), :by, :by "
                                + "FROM platform.chat_widget_site "
                                + "WHERE tenant_id = :tenant AND workspace_id = :workspace AND id = :site "
                                + "ON CONFLICT (tenant_id, widget_site_id) DO UPDATE "
                                + "SET settings = excluded.settings, updated_at = now(), "
                                + "updated_by = excluded.updated_by "
                                + "RETURNING settings::text settings, updated_at")
                .param("settings", json.writeValueAsString(attributes)).param("by", staff.userId().toString())
                .param("tenant", tenantId).param("workspace", workspaceId).param("site", siteId)
                .query((rs, i) -> savedConfig(rs)).optional().orElseThrow(ChatError.NOT_FOUND::refuse));
    }

    private SavedConfig savedConfig(ResultSet rs) throws SQLException {
        var updatedAt = rs.getObject("updated_at", OffsetDateTime.class);
        return new SavedConfig(attributes(rs), updatedAt == null ? null : updatedAt.toInstant());
    }

    // Only save() writes the column, and only strings
    @SuppressWarnings("unchecked")
    private Map<String, String> attributes(ResultSet rs) throws SQLException {
        String settings = rs.getString("settings");
        return settings == null ? null : json.readValue(settings, Map.class);
    }
}
