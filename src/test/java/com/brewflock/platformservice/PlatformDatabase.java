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
 * Testcontainers removes it when the JVM ends. Skips the test if the platform-db checkout is not there; in CI
 * ({@code CI=true}) that is a failure, since a skipped test proves nothing.
 */
public record PlatformDatabase(PostgreSQLContainer container, JdbcTemplate admin) {
    public static final String APP_ROLE = "platform_app";
    public static final String APP_PASSWORD = "it-app-password";

    private static PlatformDatabase shared;

    /** platform-db's migrations; its SQL checks are next to them. */
    public static Path directory() {
        return Path.of(System.getenv().getOrDefault("PLATFORM_DB_MIGRATIONS_DIR",
                "../../DB/platform-db/db/migrations"));
    }

    public static synchronized PlatformDatabase start() {
        if (shared != null) {
            return shared;
        }
        Path ddl = directory().resolve("ddl");
        String missing = "platform-db migrations not found at " + ddl.toAbsolutePath()
                + "; set PLATFORM_DB_MIGRATIONS_DIR";
        if ("true".equals(System.getenv("CI")) && !Files.isDirectory(ddl)) {
            throw new IllegalStateException(missing);
        }
        assumeTrue(Files.isDirectory(ddl), missing);

        // Every Spring context the run keeps cached holds its own pool
        var postgres = new PostgreSQLContainer("postgres:18-alpine")
                .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");
        postgres.start();
        // Two streams with their own history, as platform-db's migrator has: ddl, then the reference data in dml.
        // The non-transactional lock lets a migration use CREATE INDEX CONCURRENTLY without deadlocking.
        for (String stream : new String[] {"ddl", "dml"}) {
            Flyway.configure()
                    .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("filesystem:" + ddl.resolveSibling(stream).toAbsolutePath())
                    .table("flyway_" + stream + "_history")
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
                    .load()
                    .migrate();
        }

        var admin = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // As platform-db's deploy/ops/bootstrap/roles.sql does (it uses psql variables and cannot run over JDBC):
        // platform_app is the login, and its table rights come from platform_app_rw, granted by the migrations.
        admin.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_PASSWORD + "'");
        admin.execute("GRANT platform_app_rw TO " + APP_ROLE);
        admin.execute("ALTER ROLE " + APP_ROLE + " SET lock_timeout = '10s'");
        shared = new PlatformDatabase(postgres, admin);
        return shared;
    }
}
