package com.brewflock.platformservice.tenancy.internal;

import com.brewflock.platformservice.PlatformDatabase;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One pooled connection, so every use shares it: nothing may survive a transaction. */
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=1")
class PoolIsolationIT {

    private static final String A = "00000000-0000-4000-8000-0000000000aa";
    private static final String B = "00000000-0000-4000-8000-0000000000bb";

    @Autowired
    private DataSource dataSource;
    @Autowired
    private TenantTransaction tenants;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
    }

    @Test
    void aTenantSettingDoesNotOutliveItsTransactionOnAPooledConnection() {
        JdbcTemplate admin = PlatformDatabase.start().admin();
        admin.update("INSERT INTO platform.tenant (id, tenant_key, name) VALUES (?::uuid, 'pool-a', 'A'), "
                + "(?::uuid, 'pool-b', 'B') ON CONFLICT DO NOTHING", A, B);
        JdbcTemplate app = new JdbcTemplate(dataSource);

        assertThat(tenants.forTenant(UUID.fromString(A), () -> visible(app))).containsExactly("pool-a");
        assertClean(app);
        assertThat(tenants.forTenant(UUID.fromString(B), () -> visible(app))).containsExactly("pool-b");
        assertThatThrownBy(() -> tenants.forTenant(UUID.fromString(A), () -> {
            throw new IllegalStateException("rolled back");
        })).isInstanceOf(IllegalStateException.class);
        tenants.forUser(UUID.fromString(A), () -> visible(app));
        assertClean(app);
        assertThatThrownBy(() -> tenants.forTenant(UUID.fromString(A),
                () -> tenants.forTenant(UUID.fromString(B), () -> visible(app))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot run inside another");
    }

    private static void assertClean(JdbcTemplate app) {
        assertThat(visible(app)).isEmpty();
        assertThat(app.queryForObject("SELECT coalesce(current_setting('app.tenant_id', true), '') "
                + "|| coalesce(current_setting('app.user_id', true), '')", String.class)).isEmpty();
    }

    private static List<String> visible(JdbcTemplate app) {
        return app.queryForList("SELECT tenant_key FROM platform.tenant", String.class);
    }
}
