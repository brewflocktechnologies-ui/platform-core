package com.brewflock.platformservice.authorization;

import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import com.brewflock.platformservice.problem.DomainException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static com.brewflock.platformservice.authorization.Permissions.CHAT_AGENT;
import static com.brewflock.platformservice.authorization.Permissions.CHAT_CONFIGURE;
import static com.brewflock.platformservice.authorization.Permissions.CHAT_SUPERVISE;
import static com.brewflock.platformservice.authorization.Permissions.MEMBER_MANAGE;
import static com.brewflock.platformservice.authorization.Permissions.ORGANIZATION_MANAGE;
import static com.brewflock.platformservice.authorization.Permissions.ORGANIZATION_READ;
import static com.brewflock.platformservice.authorization.Permissions.TENANT_MANAGE;
import static com.brewflock.platformservice.authorization.Permissions.TENANT_READ;
import static com.brewflock.platformservice.authorization.Permissions.WORKSPACE_MANAGE;
import static com.brewflock.platformservice.authorization.Permissions.WORKSPACE_MEMBERS;
import static com.brewflock.platformservice.authorization.Permissions.WORKSPACE_READ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What every role holds at every level, on the real schema and reference data, as the application role. */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthorizationIT {

    private static final Set<String> EVERYTHING = Set.of(TENANT_READ, TENANT_MANAGE, MEMBER_MANAGE, ORGANIZATION_READ,
            ORGANIZATION_MANAGE, WORKSPACE_READ, WORKSPACE_MANAGE, WORKSPACE_MEMBERS, Permissions.SUPPORT_MANAGE, Permissions.DESIGN_MANAGE, CHAT_CONFIGURE);
    private static final Set<String> TENANT_ADMIN = Set.of(TENANT_READ, MEMBER_MANAGE, ORGANIZATION_READ,
            ORGANIZATION_MANAGE, WORKSPACE_READ, WORKSPACE_MANAGE, WORKSPACE_MEMBERS, Permissions.SUPPORT_MANAGE, Permissions.DESIGN_MANAGE, CHAT_CONFIGURE);
    private static final Set<String> NOTHING = Set.of();

    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private PlatformTransactionManager transactions;

    private final UUID tenant = UUID.randomUUID();
    private final UUID otherTenant = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private final UUID otherOrganization = UUID.randomUUID();
    private final UUID workspace = UUID.randomUUID();
    private JdbcTemplate admin;
    private UUID owner;
    private UUID tenantAdmin;
    private UUID plainMember;
    private UUID orgAdmin;
    private UUID orgMember;
    private UUID workspaceAdmin;
    private UUID workspaceMember;
    private UUID revoked;
    private UUID outsider;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @BeforeAll
    void seed() {
        admin = PlatformDatabase.start().admin();
        for (UUID id : new UUID[] {tenant, otherTenant}) {
            admin.update("INSERT INTO platform.tenant (id, tenant_key, name, status) VALUES (?, ?, 'T', 'ACTIVE')",
                    id, "az-" + id.toString().substring(0, 18));
        }
        admin.update("INSERT INTO platform.organization (id, tenant_id, name) VALUES (?, ?, 'O'), (?, ?, 'P')",
                organization, tenant, otherOrganization, otherTenant);
        admin.update("INSERT INTO platform.workspace (id, tenant_id, organization_id, name) VALUES (?, ?, ?, 'W')",
                workspace, tenant, organization);
        owner = member("TENANT_OWNER", null, null);
        tenantAdmin = member("TENANT_ADMIN", null, null);
        plainMember = member("TENANT_MEMBER", null, null);
        orgAdmin = member("TENANT_MEMBER", "ORG_ADMIN", null);
        orgMember = member("TENANT_MEMBER", "ORG_MEMBER", null);
        workspaceAdmin = member("TENANT_MEMBER", "ORG_MEMBER", "WORKSPACE_ADMIN");
        workspaceMember = member("TENANT_MEMBER", "ORG_MEMBER", "WORKSPACE_MEMBER");
        revoked = member("TENANT_OWNER", "ORG_ADMIN", "WORKSPACE_ADMIN");
        admin.update("UPDATE platform.tenant_membership SET status = 'REVOKED' WHERE user_id = ?", revoked);
        outsider = UUID.randomUUID();
    }

    @Test
    void eachRoleHoldsExactlyItsPermissionsAtEachLevel() {
        expect(owner, EVERYTHING, EVERYTHING, EVERYTHING, NOTHING);
        expect(tenantAdmin, TENANT_ADMIN, TENANT_ADMIN, TENANT_ADMIN, NOTHING);
        expect(plainMember, Set.of(TENANT_READ), Set.of(TENANT_READ), Set.of(TENANT_READ), NOTHING);
        Set<String> manager = Set.of(TENANT_READ, ORGANIZATION_READ, ORGANIZATION_MANAGE, WORKSPACE_READ,
                WORKSPACE_MANAGE, WORKSPACE_MEMBERS);
        expect(orgAdmin, Set.of(TENANT_READ), manager, manager, NOTHING);
        Set<String> organizationMember = Set.of(TENANT_READ, ORGANIZATION_READ);
        expect(orgMember, Set.of(TENANT_READ), organizationMember, organizationMember, NOTHING);
        expect(workspaceAdmin, Set.of(TENANT_READ), organizationMember,
                Set.of(TENANT_READ, ORGANIZATION_READ, WORKSPACE_READ, WORKSPACE_MANAGE, WORKSPACE_MEMBERS,
                        CHAT_CONFIGURE, CHAT_AGENT, CHAT_SUPERVISE),
                Set.of(WORKSPACE_READ, WORKSPACE_MANAGE, WORKSPACE_MEMBERS, CHAT_CONFIGURE, CHAT_AGENT, CHAT_SUPERVISE));
        expect(workspaceMember, Set.of(TENANT_READ), organizationMember,
                Set.of(TENANT_READ, ORGANIZATION_READ, WORKSPACE_READ, CHAT_AGENT), Set.of(WORKSPACE_READ, CHAT_AGENT));
    }

    @Test
    void aRevokedOrUnknownUserGetsNothingDespiteRowsBelow() {
        for (UUID user : new UUID[] {revoked, outsider}) {
            in(tenant, () -> {
                assertThatThrownBy(() -> authorization.requireTenant(user, tenant, TENANT_READ))
                        .isInstanceOf(DomainException.class).hasMessage("Access denied");
                assertThat(authorization.onOrganization(user, tenant, organization)).isEmpty();
                assertThat(authorization.onWorkspace(user, tenant, workspace)).isEmpty();
                assertThat(authorization.insideWorkspace(user, tenant, workspace)).isEmpty();
                assertThat(authorization.forRemovalInWorkspace(user, tenant, workspace)).isEmpty();
                return null;
            });
        }
    }

    @Test
    void anotherTenantsResourcesGiveNothingAndSoDoesAMissingTenantSetting() {
        in(tenant, () -> {
            assertThat(authorization.onOrganization(owner, tenant, otherOrganization)).isEmpty();
            assertThat(authorization.onOrganization(owner, otherTenant, otherOrganization)).isEmpty();
            assertThatThrownBy(() -> authorization.requireTenant(owner, otherTenant, TENANT_READ))
                    .isInstanceOf(DomainException.class);
            return null;
        });
        // No app.tenant_id: row-level security shows nothing, so the answer is no
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(authorization.onOrganization(owner, tenant, organization)).isEmpty();
            assertThatThrownBy(() -> authorization.requireTenant(owner, tenant, TENANT_READ))
                    .isInstanceOf(DomainException.class);
        });
    }

    @Test
    void aSuspendedOrganizationClosesEverythingButRemoval() {
        admin.update("UPDATE platform.organization SET status = 'SUSPENDED' WHERE id = ?", organization);
        try {
            in(tenant, () -> {
                assertThat(authorization.onOrganization(orgAdmin, tenant, organization)).containsExactly(TENANT_READ);
                assertThat(authorization.insideWorkspace(workspaceMember, tenant, workspace)).isEmpty();
                assertThat(authorization.forRemovalInOrganization(orgAdmin, tenant, organization))
                        .contains(ORGANIZATION_MANAGE);
                return null;
            });
        } finally {
            admin.update("UPDATE platform.organization SET status = 'ACTIVE' WHERE id = ?", organization);
        }
    }

    private void expect(UUID user, Set<String> onTenant, Set<String> onOrganization, Set<String> onWorkspace,
                        Set<String> inside) {
        in(tenant, () -> {
            assertThat(authorization.requireTenant(user, tenant, TENANT_READ).permissions())
                    .containsExactlyInAnyOrderElementsOf(onTenant);
            assertThat(authorization.onOrganization(user, tenant, organization))
                    .containsExactlyInAnyOrderElementsOf(onOrganization);
            assertThat(authorization.onWorkspace(user, tenant, workspace))
                    .containsExactlyInAnyOrderElementsOf(onWorkspace);
            assertThat(authorization.insideWorkspace(user, tenant, workspace))
                    .containsExactlyInAnyOrderElementsOf(inside);
            return null;
        });
    }

    private <T> T in(UUID tenantId, Supplier<T> work) {
        var app = new JdbcTemplate(dataSource);
        return new TransactionTemplate(transactions).execute(status -> {
            app.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
            return work.get();
        });
    }

    private UUID member(String tenantRole, String organizationRole, String workspaceRole) {
        UUID user = UUID.randomUUID();
        admin.update("INSERT INTO platform.platform_user (id) VALUES (?)", user);
        admin.update("INSERT INTO platform.tenant_membership (tenant_id, user_id, role_code) VALUES (?, ?, ?)",
                tenant, user, tenantRole);
        if (organizationRole != null) {
            admin.update("INSERT INTO platform.organization_membership (tenant_id, organization_id, user_id, role_code) "
                    + "VALUES (?, ?, ?, ?)", tenant, organization, user, organizationRole);
        }
        if (workspaceRole != null) {
            admin.update("INSERT INTO platform.workspace_membership (tenant_id, workspace_id, user_id, role_code) "
                    + "VALUES (?, ?, ?, ?)", tenant, workspace, user, workspaceRole);
        }
        return user;
    }
}
