package com.brewflock.platformservice;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A throwaway Unleash with its own database, the version platform-infra runs. One per test run;
 * Testcontainers removes it when the JVM ends.
 */
public final class UnleashServer {

    public static final String CLIENT_TOKEN = "default:development.it-client-secret";
    private static final String ADMIN_TOKEN = "*:*.it-admin-secret";

    private static UnleashServer shared;

    private final GenericContainer<?> unleash;
    private final HttpClient http = HttpClient.newHttpClient();

    private UnleashServer() {
        Network network = Network.newNetwork();
        var database = new PostgreSQLContainer("postgres:18-alpine").withNetwork(network)
                .withNetworkAliases("unleash-db").withDatabaseName("unleash").withUsername("unleash")
                .withPassword("unleash");
        database.start();
        unleash = new GenericContainer<>("unleashorg/unleash-server:8.4.0").withNetwork(network)
                .withEnv("DATABASE_HOST", "unleash-db")
                .withEnv("DATABASE_NAME", "unleash")
                .withEnv("DATABASE_USERNAME", "unleash")
                .withEnv("DATABASE_PASSWORD", "unleash")
                .withEnv("DATABASE_SSL", "false")
                .withEnv("INIT_BACKEND_API_TOKENS", CLIENT_TOKEN)
                .withEnv("INIT_ADMIN_API_TOKENS", ADMIN_TOKEN)
                .withEnv("SEND_TELEMETRY", "false")
                .withExposedPorts(4242)
                .waitingFor(Wait.forHttp("/health").forPort(4242).withStartupTimeout(Duration.ofMinutes(3)));
        unleash.start();
    }

    public static synchronized UnleashServer start() {
        if (shared == null) {
            shared = new UnleashServer();
        }
        return shared;
    }

    public String url() {
        return "http://" + unleash.getHost() + ":" + unleash.getMappedPort(4242) + "/api";
    }

    /** Creates the flag if needed and switches it for the development environment. */
    public void set(String flag, boolean on) {
        admin("POST", "/admin/projects/default/features", "{\"name\":\"" + flag + "\",\"type\":\"release\"}", 201, 409);
        admin("POST", "/admin/projects/default/features/" + flag + "/environments/development/" + (on ? "on" : "off"),
                "", 200);
    }

    /** Switches the flag on for one tenant only, by a constraint on the context the application sends. */
    public void onlyFor(String flag, String tenantId) {
        set(flag, true);
        removeStrategies(flag);
        admin("POST", "/admin/projects/default/features/" + flag + "/environments/development/strategies",
                "{\"name\":\"default\",\"constraints\":[{\"contextName\":\"tenantId\",\"operator\":\"IN\","
                        + "\"values\":[\"" + tenantId + "\"]}]}", 200);
        admin("POST", "/admin/projects/default/features/" + flag + "/environments/development/on", "", 200);
    }

    /** Leaves the flag without strategies, so that the next switch on applies to everyone again. */
    public void removeStrategies(String flag) {
        String base = "/admin/projects/default/features/" + flag + "/environments/development/strategies";
        Matcher ids = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(get(base));
        while (ids.find()) {
            admin("DELETE", base + "/" + ids.group(1), "", 200);
        }
    }

    private String get(String path) {
        try {
            var request = HttpRequest.newBuilder(URI.create(url() + path)).header("Authorization", ADMIN_TOKEN).build();
            return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A frozen server: connections hang, as in a real outage, and the port stays the same. */
    public void pause() {
        DockerClientFactory.instance().client().pauseContainerCmd(unleash.getContainerId()).exec();
    }

    public void resume() {
        DockerClientFactory.instance().client().unpauseContainerCmd(unleash.getContainerId()).exec();
    }

    private void admin(String method, String path, String body, int... expected) {
        try {
            var request = HttpRequest.newBuilder(URI.create(url() + path))
                    .header("Authorization", ADMIN_TOKEN).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            for (int accepted : expected) {
                if (status == accepted) {
                    return;
                }
            }
            throw new IllegalStateException(method + " " + path + " answered " + status);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
