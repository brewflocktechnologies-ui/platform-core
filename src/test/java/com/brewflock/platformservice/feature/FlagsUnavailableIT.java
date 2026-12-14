package com.brewflock.platformservice.feature;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.TestIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A first start while Unleash cannot be reached: the application starts and the documented defaults apply. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FlagsUnavailableIT {

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIssuer.register(registry);
        registry.add("app.flags.unleash-url", () -> "http://127.0.0.1:1/api");
        registry.add("app.flags.unleash-token", () -> "default:development.none");
        // No backup from an earlier run
        registry.add("app.flags.backup-file",
                () -> System.getProperty("java.io.tmpdir") + "/flags-none-" + UUID.randomUUID() + ".json");
    }

    @Test
    void humanChatStaysAvailableAndNothingNewerDoes() {
        var api = new ApiClient(port);
        Person admin = api.person("platform-admin");
        Person owner = api.person();
        String tenant = api.tenantOwnedBy(admin, owner);
        api.call("PUT", "/api/v1/tenants/" + tenant + "/subscription", admin, null,
                "{\"plan\":\"ENTERPRISE\",\"status\":\"ACTIVE\"}");
        String base = "/api/v1/tenants/" + tenant + "/capabilities/";

        assertThat(api.call("GET", base + "HUMAN_CHAT", owner, null, null).string("allowed")).isEqualTo("true");
        assertThat(api.call("GET", base + "AI_CHAT", owner, null, null).string("entitled")).isEqualTo("true");
        assertThat(api.call("GET", base + "AI_CHAT", owner, null, null).string("allowed")).isEqualTo("false");
    }
}
