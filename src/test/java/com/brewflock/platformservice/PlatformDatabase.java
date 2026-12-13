package com.brewflock.platformservice;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A throwaway PostgreSQL with the platform-db schema and the application's least-privilege role, for
 * integration tests. One per test run, shared by every test class (each seeds its own tenants);
 * Testcontainers removes it when the JVM ends. Skips the test if the platform-db checkout is not there.
 */
public record PlatformDatabase(PostgreSQLContainer container, JdbcTemplate admin) {
    public static final String APP_ROLE = "platform_app";
    public static final String APP_PASSWORD = "it-app-password";

    private static PlatformDatabase shared;

    public static synchronized PlatformDatabase start() {
        if (shared != null) {
            return shared;
        }
        Path ddl = Path.of(System.getenv().getOrDefault("PLATFORM_DB_MIGRATIONS_DIR", "../../DB/platform-db/db/migrations"))
                .resolve("ddl");
        assumeTrue(Files.isDirectory(ddl),
                "platform-db migrations not found at " + ddl.toAbsolutePath() + "; set PLATFORM_DB_MIGRATIONS_DIR");

        var postgres = new PostgreSQLContainer("postgres:18-alpine");
        postgres.start();
        // Only the ddl stream: platform-db versions ddl and dml separately and the numbers overlap.
        // The non-transactional lock lets a migration use CREATE INDEX CONCURRENTLY without deadlocking.
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("filesystem:" + ddl.toAbsolutePath())
                .configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
                .load()
                .migrate();

        var admin = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // Copy of the platform_app grants in platform-db's deploy/ops/bootstrap/roles.sql. That script
        // uses psql variables and cannot run over JDBC. Keep the two in step.
        admin.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_PASSWORD + "'");
        admin.execute("GRANT USAGE ON SCHEMA platform TO " + APP_ROLE);
        admin.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA platform TO " + APP_ROLE);
        admin.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA platform TO " + APP_ROLE);
        shared = new PlatformDatabase(postgres, admin);
        return shared;
    }
}
