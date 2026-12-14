package com.brewflock.platformservice.organization.internal;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * All SQL of the module. Every statement runs inside TenantAccess and also filters by tenant: row-level
 * security is the backstop, not the only filter.
 */
@Repository
class OrganizationStore {

    private static final String ORGANIZATION = "SELECT id, NULL::uuid AS organization_id, name, status, created_at "
            + "FROM platform.organization ";
    private static final String WORKSPACE = "SELECT id, organization_id, name, status, created_at FROM platform.workspace ";

    private static final RowMapper<Unit> UNIT = (rs, i) -> new Unit(rs.getObject("id", UUID.class),
            rs.getObject("organization_id", UUID.class), rs.getString("name"), Status.valueOf(rs.getString("status")),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcClient jdbc;

    OrganizationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Unit> organization(UUID tenant, UUID id) {
        return jdbc.sql(ORGANIZATION + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).query(UNIT).optional();
    }

    Optional<Unit> workspace(UUID tenant, UUID id) {
        return jdbc.sql(WORKSPACE + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).query(UNIT).optional();
    }

    /** All of them, or only those where {@code onlyMember} holds an active membership. */
    List<Unit> organizations(UUID tenant, UUID onlyMember, int size, long offset) {
        return jdbc.sql(ORGANIZATION + "WHERE tenant_id = :tenant" + own(Level.ORGANIZATION, "organization")
                        + " ORDER BY created_at, id LIMIT :size OFFSET :offset")
                .param("tenant", tenant).param("member", onlyMember).param("size", size).param("offset", offset)
                .query(UNIT).list();
    }

    long organizationCount(UUID tenant, UUID onlyMember) {
        return jdbc.sql("SELECT count(*) FROM platform.organization WHERE tenant_id = :tenant"
                        + own(Level.ORGANIZATION, "organization"))
                .param("tenant", tenant).param("member", onlyMember).query(Long.class).single();
    }

    /** Of one organization, or of the whole tenant when {@code organization} is null. */
    List<Unit> workspaces(UUID tenant, UUID organization, UUID onlyMember, int size, long offset) {
        return jdbc.sql(WORKSPACE + "WHERE tenant_id = :tenant "
                        + "AND (CAST(:organization AS uuid) IS NULL OR organization_id = :organization)"
                        + own(Level.WORKSPACE, "workspace") + " ORDER BY created_at, id LIMIT :size OFFSET :offset")
                .param("tenant", tenant).param("organization", organization).param("member", onlyMember)
                .param("size", size).param("offset", offset).query(UNIT).list();
    }

    long workspaceCount(UUID tenant, UUID organization, UUID onlyMember) {
        return jdbc.sql("SELECT count(*) FROM platform.workspace WHERE tenant_id = :tenant "
                        + "AND (CAST(:organization AS uuid) IS NULL OR organization_id = :organization)"
                        + own(Level.WORKSPACE, "workspace"))
                .param("tenant", tenant).param("organization", organization).param("member", onlyMember)
                .query(Long.class).single();
    }

    private static String own(Level level, String unitTable) {
        return " AND (CAST(:member AS uuid) IS NULL OR EXISTS (SELECT 1 FROM " + level.table + " m "
                + "WHERE m.tenant_id = :tenant AND m." + level.parentColumn + " = " + unitTable + ".id "
                + "AND m.user_id = :member AND m.status = 'ACTIVE'))";
    }

    void insertOrganization(UUID tenant, UUID id, String name, UUID actor) {
        jdbc.sql("INSERT INTO platform.organization (id, tenant_id, name, created_by, updated_by) "
                        + "VALUES (:id, :tenant, :name, :actor, :actor)")
                .param("id", id).param("tenant", tenant).param("name", name).param("actor", actor.toString()).update();
    }

    void insertWorkspace(UUID tenant, UUID id, UUID organization, String name, UUID actor) {
        jdbc.sql("INSERT INTO platform.workspace (id, tenant_id, organization_id, name, created_by, updated_by) "
                        + "VALUES (:id, :tenant, :organization, :name, :actor, :actor)")
                .param("id", id).param("tenant", tenant).param("organization", organization).param("name", name)
                .param("actor", actor.toString()).update();
    }

    /** {@code table} is "organization" or "workspace", chosen by this module, never by a caller. */
    void update(String table, UUID tenant, UUID id, String name, Status status, UUID actor) {
        jdbc.sql("UPDATE platform." + table + " SET name = :name, status = :status, updated_by = :actor "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).param("name", name).param("status", status.name())
                .param("actor", actor.toString()).update();
    }

    private static RowMapper<Member> member(Level level) {
        return (rs, i) -> new Member(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                level.role(rs.getString("role_code")), "ACTIVE".equals(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant());
    }

    private static String memberSelect(Level level) {
        return "SELECT id, user_id, role_code, status, created_at FROM " + level.table + " "
                + "WHERE tenant_id = :tenant AND " + level.parentColumn + " = :parent ";
    }

    Optional<Member> member(Level level, UUID tenant, UUID parent, UUID id) {
        return jdbc.sql(memberSelect(level) + "AND id = :id")
                .param("tenant", tenant).param("parent", parent).param("id", id).query(member(level)).optional();
    }

    Optional<Member> memberOf(Level level, UUID tenant, UUID parent, UUID user) {
        return jdbc.sql(memberSelect(level) + "AND user_id = :user")
                .param("tenant", tenant).param("parent", parent).param("user", user).query(member(level)).optional();
    }

    List<Member> members(Level level, UUID tenant, UUID parent, int size, long offset) {
        return jdbc.sql(memberSelect(level) + "ORDER BY created_at, id LIMIT :size OFFSET :offset")
                .param("tenant", tenant).param("parent", parent).param("size", size).param("offset", offset)
                .query(member(level)).list();
    }

    long memberCount(Level level, UUID tenant, UUID parent) {
        return jdbc.sql("SELECT count(*) FROM " + level.table + " WHERE tenant_id = :tenant AND "
                        + level.parentColumn + " = :parent")
                .param("tenant", tenant).param("parent", parent).query(Long.class).single();
    }

    boolean activeTenantMember(UUID tenant, UUID user) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant_membership m "
                        + "JOIN platform.platform_user u ON u.id = m.user_id AND u.status = 'ACTIVE' "
                        + "WHERE m.tenant_id = :tenant AND m.user_id = :user AND m.status = 'ACTIVE'")
                .param("tenant", tenant).param("user", user).query(Integer.class).single() == 1;
    }

    UUID insertMember(Level level, UUID tenant, UUID parent, UUID user, Role role, UUID actor) {
        return jdbc.sql("INSERT INTO " + level.table + " (tenant_id, " + level.parentColumn
                        + ", user_id, role_code, created_by, updated_by) "
                        + "VALUES (:tenant, :parent, :user, :role, :actor, :actor) RETURNING id")
                .param("tenant", tenant).param("parent", parent).param("user", user).param("role", level.code(role))
                .param("actor", actor.toString()).query(UUID.class).single();
    }

    void updateMember(Level level, UUID tenant, UUID id, Role role, boolean active, UUID actor) {
        jdbc.sql("UPDATE " + level.table + " SET role_code = :role, status = :status, updated_by = :actor "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant).param("id", id).param("role", level.code(role))
                .param("status", active ? "ACTIVE" : "REVOKED").param("actor", actor.toString()).update();
    }

    /** Revokes the user's active workspace memberships, in one organization or (null) in the whole tenant. */
    List<UUID> revokeWorkspaces(UUID tenant, UUID organization, UUID user, UUID actor) {
        return jdbc.sql("UPDATE platform.workspace_membership m SET status = 'REVOKED', updated_by = :actor "
                        + "WHERE m.tenant_id = :tenant AND m.user_id = :user AND m.status = 'ACTIVE' "
                        + "AND (CAST(:organization AS uuid) IS NULL OR EXISTS (SELECT 1 FROM platform.workspace w "
                        + "WHERE w.tenant_id = :tenant AND w.id = m.workspace_id AND w.organization_id = :organization)) "
                        + "RETURNING m.id")
                .param("tenant", tenant).param("organization", organization).param("user", user)
                .param("actor", actor.toString()).query(UUID.class).list();
    }

    List<UUID> revokeOrganizations(UUID tenant, UUID user, UUID actor) {
        return jdbc.sql("UPDATE platform.organization_membership SET status = 'REVOKED', updated_by = :actor "
                        + "WHERE tenant_id = :tenant AND user_id = :user AND status = 'ACTIVE' RETURNING id")
                .param("tenant", tenant).param("user", user).param("actor", actor.toString())
                .query(UUID.class).list();
    }

    Set<String> permissions(Level level, Role role) {
        return Set.copyOf(jdbc.sql("SELECT permission_code FROM platform.role_permission WHERE role_code = :role")
                .param("role", level.code(role)).query(String.class).list());
    }
}
