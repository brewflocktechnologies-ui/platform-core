package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.PlatformDatabase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * platform-db's own isolation checks, run against the database these tests use: {@code rls.sql} (every
 * tenant table, the one unscoped read) and {@code chat_rls.sql} (each chat table as {@code platform_app}:
 * nothing without a tenant or across tenants, writes refused). Both roll everything back.
 */
class ChatRlsIT {

    @ParameterizedTest
    @ValueSource(strings = {"rls.sql", "chat_rls.sql"})
    void platformDbsIsolationChecksPass(String script) throws IOException, InterruptedException {
        var container = PlatformDatabase.start().container();
        container.copyFileToContainer(
                MountableFile.forHostPath(PlatformDatabase.directory().resolveSibling("tests").resolve(script)),
                "/tmp/" + script);

        var result = container.execInContainer("psql", "-U", container.getUsername(), "-d",
                container.getDatabaseName(), "-v", "ON_ERROR_STOP=1", "-f", "/tmp/" + script);

        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
