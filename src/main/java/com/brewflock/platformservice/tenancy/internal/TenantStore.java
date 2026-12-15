package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.tenancy.internal.domain.MemberRole;
import com.brewflock.platformservice.tenancy.internal.domain.Membership;
import com.brewflock.platformservice.tenancy.internal.domain.MembershipStatus;
import com.brewflock.platformservice.tenancy.internal.domain.Tenant;
import com.brewflock.platformservice.tenancy.internal.domain.TenantStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * All SQL of the module. Every statement runs inside a TenantTransaction and also filters by tenant:
 * row-level security is the backstop, not the only filter.
 */
@Repository
class TenantStore {

    private static final String TENANT = "SELECT id, tenant_key, name, status, created_at, updated_at FROM platform.tenant ";
    private static final String MEMBERSHIP = "SELECT id, user_id, role_code, status, created_at, revoked_at "
            + "FROM platform.tenant_membership ";

    private static final RowMapper<Tenant> TENANT_ROW = (rs, i) -> new Tenant(rs.getObject("id", UUID.class),
            rs.getString("tenant_key"), rs.getString("name"), TenantStatus.valueOf(rs.getString("status")),
            instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("updated_at")));
    private static final RowMapper<Membership> MEMBERSHIP_ROW = (rs, i) -> new Membership(
            rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
            MemberRole.fromCode(rs.getString("role_code")), MembershipStatus.valueOf(rs.getString("status")),
            instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("revoked_at")));

    /** A membership of the signed-in user with the tenant it belongs to. */
    record OwnTenant(UUID tenantId, String tenantKey, String name, TenantStatus status, MemberRole role) {
    }

    record Request(String hash, UUID resourceId) {
    }

    private final JdbcClient jdbc;

    TenantStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static final String REGISTRY_FILTER = "WHERE (CAST(:status AS text) IS NULL OR t.status = CAST(:status AS text)) "
            + "AND (CAST(:like AS text) IS NULL OR t.name ILIKE :like ESCAPE '\\' OR t.tenant_key ILIKE :like ESCAPE '\\') ";

    /** Needs the platform-admin setting (TenantTransaction.forPlatformAdmin): reads across tenants. */
    List<TenantRegistry.TenantSummary> summaries(String like, String status, int limit, long offset) {
        return jdbc.sql("SELECT t.id, t.tenant_key, t.name, t.status, t.created_at, "
                        + "(SELECT count(*) FROM platform.tenant_membership m WHERE m.tenant_id = t.id AND m.status = 'ACTIVE') AS members, "
                        + "(SELECT p.code FROM platform.subscription s JOIN platform.plan p ON p.id = s.plan_id "
                        + "  WHERE s.tenant_id = t.id AND s.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE') "
                        + "  ORDER BY s.starts_at DESC LIMIT 1) AS plan "
                        + "FROM platform.tenant t " + REGISTRY_FILTER + "ORDER BY t.created_at DESC, t.id LIMIT :limit OFFSET :offset")
                .param("like", like).param("status", status).param("limit", limit).param("offset", offset)
                .query((rs, i) -> new TenantRegistry.TenantSummary(rs.getObject("id", UUID.class), rs.getString("tenant_key"),
                        rs.getString("name"), TenantStatus.valueOf(rs.getString("status")),
                        instant(rs.getTimestamp("created_at")), rs.getLong("members"), rs.getString("plan")))
                .list();
    }

    long summaryCount(String like, String status) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant t " + REGISTRY_FILTER)
                .param("like", like).param("status", status).query(Long.class).single();
    }

    List<TenantRegistry.MemberDetail> memberDetails(UUID tenantId, int limit, long offset) {
        return jdbc.sql("SELECT m.id, m.user_id, u.display_name, u.email, m.role_code, m.status, m.created_at "
                        + "FROM platform.tenant_membership m JOIN platform.platform_user u ON u.id = m.user_id "
                        + "WHERE m.tenant_id = :tenant ORDER BY m.created_at, m.id LIMIT :limit OFFSET :offset")
                .param("tenant", tenantId).param("limit", limit).param("offset", offset)
                .query((rs, i) -> new TenantRegistry.MemberDetail(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getString("display_name"), rs.getString("email"), MemberRole.fromCode(rs.getString("role_code")),
                        MembershipStatus.valueOf(rs.getString("status")), instant(rs.getTimestamp("created_at"))))
                .list();
    }

    List<TenantRegistry.AuditEntry> audit(UUID tenantId, int limit, long offset) {
        return jdbc.sql("SELECT id, actor_user_id, action, resource_type, resource_id, created_at "
                        + "FROM platform.tenant_audit_event WHERE tenant_id = :tenant "
                        + "ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("tenant", tenantId).param("limit", limit).param("offset", offset)
                .query((rs, i) -> new TenantRegistry.AuditEntry(rs.getObject("id", UUID.class), rs.getObject("actor_user_id", UUID.class),
                        rs.getString("action"), rs.getString("resource_type"), rs.getObject("resource_id", UUID.class),
                        instant(rs.getTimestamp("created_at"))))
                .list();
    }

    long auditCount(UUID tenantId) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant_audit_event WHERE tenant_id = :tenant")
                .param("tenant", tenantId).query(Long.class).single();
    }

    java.util.Map<UUID, TenantMembers.Person> people(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        var found = new java.util.HashMap<UUID, TenantMembers.Person>();
        jdbc.sql("SELECT id, display_name, email FROM platform.platform_user WHERE id IN (:ids)").param("ids", ids)
                .query((rs, i) -> new TenantMembers.Person(rs.getObject("id", UUID.class), rs.getString("display_name"), rs.getString("email")))
                .list().forEach(p -> found.put(p.id(), p));
        return found;
    }

    /** One active user by their whole e-mail address, ignoring case; never a partial match. */
    Optional<TenantMembers.Person> activeUserByEmail(String email) {
        return jdbc.sql("SELECT id, display_name, email FROM platform.platform_user "
                        + "WHERE status = 'ACTIVE' AND lower(email) = lower(:email)").param("email", email)
                .query((rs, i) -> new TenantMembers.Person(rs.getObject("id", UUID.class), rs.getString("display_name"), rs.getString("email")))
                .optional();
    }

    Optional<Tenant> tenant(UUID id) {
        return jdbc.sql(TENANT + "WHERE id = :id").param("id", id).query(TENANT_ROW).optional();
    }

    /** Also serialises every change within the tenant until the transaction ends. */
    Optional<Tenant> lockTenant(UUID id) {
        return jdbc.sql(TENANT + "WHERE id = :id FOR UPDATE").param("id", id).query(TENANT_ROW).optional();
    }

    void insertTenant(UUID id, String key, String name, UUID actor) {
        jdbc.sql("INSERT INTO platform.tenant (id, tenant_key, name, status, created_by, updated_by) "
                        + "VALUES (:id, :key, :name, 'PROVISIONING', :actor, :actor)")
                .param("id", id).param("key", key).param("name", name).param("actor", actor.toString()).update();
        jdbc.sql("INSERT INTO platform.tenant_settings (tenant_id, created_by, updated_by) VALUES (:id, :actor, :actor)")
                .param("id", id).param("actor", actor.toString()).update();
    }

    void rename(UUID id, String name, UUID actor) {
        jdbc.sql("UPDATE platform.tenant SET name = :name, updated_at = now(), updated_by = :actor WHERE id = :id")
                .param("id", id).param("name", name).param("actor", actor.toString()).update();
    }

    void status(UUID id, TenantStatus status, UUID actor) {
        jdbc.sql("UPDATE platform.tenant SET status = :status, updated_at = now(), updated_by = :actor WHERE id = :id")
                .param("id", id).param("status", status.name()).param("actor", actor.toString()).update();
    }

    /** Lets a later cache or token notice that who may do what in this tenant has changed. */
    void bumpSecurityVersion(UUID id) {
        jdbc.sql("UPDATE platform.tenant SET security_version = security_version + 1 WHERE id = :id")
                .param("id", id).update();
    }

    boolean activeUser(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM platform.platform_user WHERE id = :id AND status = 'ACTIVE'")
                .param("id", userId).query(Integer.class).single() == 1;
    }

    Optional<Membership> membership(UUID tenantId, UUID id) {
        return jdbc.sql(MEMBERSHIP + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", id).query(MEMBERSHIP_ROW).optional();
    }

    Optional<Membership> membershipOf(UUID tenantId, UUID userId) {
        return jdbc.sql(MEMBERSHIP + "WHERE tenant_id = :tenant AND user_id = :user")
                .param("tenant", tenantId).param("user", userId).query(MEMBERSHIP_ROW).optional();
    }

    List<Membership> memberships(UUID tenantId, int size, long offset) {
        return jdbc.sql(MEMBERSHIP + "WHERE tenant_id = :tenant ORDER BY created_at, id LIMIT :size OFFSET :offset")
                .param("tenant", tenantId).param("size", size).param("offset", offset).query(MEMBERSHIP_ROW).list();
    }

    long membershipCount(UUID tenantId) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant_membership WHERE tenant_id = :tenant")
                .param("tenant", tenantId).query(Long.class).single();
    }

    /** Owners other than this membership who can still sign in. */
    long otherActiveOwners(UUID tenantId, UUID membershipId) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant_membership m "
                        + "JOIN platform.platform_user u ON u.id = m.user_id AND u.status = 'ACTIVE' "
                        + "WHERE m.tenant_id = :tenant AND m.id <> :id "
                        + "AND m.role_code = 'TENANT_OWNER' AND m.status = 'ACTIVE'")
                .param("tenant", tenantId).param("id", membershipId).query(Long.class).single();
    }

    UUID insertMembership(UUID tenantId, UUID userId, MemberRole role, UUID actor) {
        return jdbc.sql("INSERT INTO platform.tenant_membership (tenant_id, user_id, role_code, created_by, updated_by) "
                        + "VALUES (:tenant, :user, :role, :actor, :actor) RETURNING id")
                .param("tenant", tenantId).param("user", userId).param("role", role.code())
                .param("actor", actor.toString()).query(UUID.class).single();
    }

    void updateMembership(UUID tenantId, UUID id, MemberRole role, MembershipStatus status, UUID actor) {
        jdbc.sql("UPDATE platform.tenant_membership SET role_code = :role, status = :status, updated_by = :actor, "
                        + "revoked_at = CASE WHEN :status = 'REVOKED' THEN now() END "
                        + "WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", id).param("role", role.code())
                .param("status", status.name()).param("actor", actor.toString()).update();
    }

    /** Requires app.user_id and no tenant: see the member_read and own_memberships policies. */
    List<OwnTenant> ownTenants(UUID userId, int size, long offset) {
        return jdbc.sql("SELECT t.id, t.tenant_key, t.name, t.status, m.role_code FROM platform.tenant_membership m "
                        + "JOIN platform.tenant t ON t.id = m.tenant_id "
                        + "WHERE m.user_id = :user AND m.status = 'ACTIVE' ORDER BY t.tenant_key LIMIT :size OFFSET :offset")
                .param("user", userId).param("size", size).param("offset", offset)
                .query((rs, i) -> new OwnTenant(rs.getObject("id", UUID.class), rs.getString("tenant_key"),
                        rs.getString("name"), TenantStatus.valueOf(rs.getString("status")),
                        MemberRole.fromCode(rs.getString("role_code"))))
                .list();
    }

    long ownTenantCount(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM platform.tenant_membership WHERE user_id = :user AND status = 'ACTIVE'")
                .param("user", userId).query(Long.class).single();
    }

    /** False when this caller already used the key; a concurrent first use waits here for its commit. */
    boolean claim(UUID userId, String key, String hash, UUID resourceId) {
        return jdbc.sql("INSERT INTO platform.idempotency_request "
                        + "(user_id, idempotency_key, request_hash, resource_id, created_by) "
                        + "VALUES (:user, :key, :hash, :resource, :actor) ON CONFLICT (user_id, idempotency_key) DO NOTHING")
                .param("user", userId).param("key", key).param("hash", hash).param("resource", resourceId)
                .param("actor", userId.toString()).update() == 1;
    }

    Request request(UUID userId, String key) {
        return jdbc.sql("SELECT request_hash, resource_id FROM platform.idempotency_request "
                        + "WHERE user_id = :user AND idempotency_key = :key")
                .param("user", userId).param("key", key)
                .query((rs, i) -> new Request(rs.getString("request_hash"), rs.getObject("resource_id", UUID.class)))
                .single();
    }

    /** Audit entry and outbox event of one change, in its transaction. Ids and role names only. */
    void record(UUID tenantId, UUID actor, String action, String resourceType, UUID resourceId, String role) {
        record(tenantId, actor, action, resourceType, resourceId, "role", role);
    }

    /** {@code detail} names the one value kept with the entry. */
    void record(UUID tenantId, UUID actor, String action, String resourceType, UUID resourceId, String detail,
                String value) {
        jdbc.sql("INSERT INTO platform.tenant_audit_event "
                        + "(tenant_id, actor_user_id, action, resource_type, resource_id, details, created_by) "
                        + "VALUES (:tenant, :actor, :action, :type, :resource, "
                        + "jsonb_strip_nulls(jsonb_build_object(CAST(:detail AS text), CAST(:value AS text))), :by)")
                .param("tenant", tenantId).param("actor", actor).param("action", action).param("type", resourceType)
                .param("resource", resourceId).param("detail", detail).param("value", value)
                .param("by", actor.toString()).update();
        jdbc.sql("INSERT INTO platform.tenant_outbox (tenant_id, event_type, aggregate_id, payload, created_by) "
                        + "VALUES (:tenant, :action, :resource, "
                        + "jsonb_build_object('tenantId', CAST(:tenant AS text), 'id', CAST(:resource AS text)), :by)")
                .param("tenant", tenantId).param("action", action).param("resource", resourceId)
                .param("by", actor.toString()).update();
    }
}
