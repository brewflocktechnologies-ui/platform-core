package com.brewflock.platformservice.chat.internal.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Centrifugo's settings and its server API. Without all four settings there is no realtime. */
@Component
public class Centrifugo {

    /** What one channel is told: identifiers only. */
    public record Publication(String channel, Map<String, Object> data) {
    }

    // Centrifugo's range for "reconnect": the client asks for a new token, and asking is where access is checked
    private static final int REVOKED = 4000;
    private static final Logger LOG = LoggerFactory.getLogger(Centrifugo.class);

    private final String tokenSecret;
    private final String publicUrl;
    private final RestClient api;
    private final JsonMapper json;

    Centrifugo(@Value("${app.chat.centrifugo.api-url:}") String apiUrl,
               @Value("${app.chat.centrifugo.api-key:}") String apiKey,
               @Value("${app.chat.centrifugo.token-secret:}") String tokenSecret,
               @Value("${app.chat.centrifugo.public-url:}") String publicUrl, JsonMapper json) {
        this.tokenSecret = tokenSecret;
        this.publicUrl = publicUrl;
        this.json = json;
        // HS256 needs a key of at least 256 bits
        boolean secretUsable = tokenSecret.getBytes(StandardCharsets.UTF_8).length >= 32;
        if (!tokenSecret.isBlank() && !secretUsable) {
            LOG.error("CENTRIFUGO_TOKEN_SECRET is shorter than 32 bytes: realtime is off");
        }
        if (apiUrl.isBlank() || apiKey.isBlank() || publicUrl.isBlank() || !secretUsable) {
            this.api = null;
            return;
        }
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        this.api = RestClient.builder().requestFactory(requests).baseUrl(apiUrl)
                .defaultHeader("X-API-Key", apiKey).build();
    }

    public boolean configured() {
        return api != null;
    }

    String tokenSecret() {
        return tokenSecret;
    }

    String publicUrl() {
        return publicUrl;
    }

    /**
     * All channels of one event in one call. Centrifugo drops a repeat of the same key on a channel, so a
     * redelivered event is seen once. False when it refused one; throws when it did not answer.
     */
    public boolean publish(String eventId, List<Publication> publications) {
        if (publications.isEmpty()) {
            return true;
        }
        var commands = publications.stream().map(publication -> {
            var publish = new LinkedHashMap<String, Object>();
            publish.put("channel", publication.channel());
            publish.put("data", publication.data());
            publish.put("idempotency_key", eventId);
            return Map.of("publish", publish);
        }).toList();
        JsonNode replies = call("/api/batch", Map.of("commands", commands)).path("replies");
        boolean taken = replies.size() == publications.size()
                && replies.valueStream().noneMatch(reply -> reply.has("error"));
        if (!taken) {
            LOG.warn("Centrifugo refused a chat publication: {}", replies);
        }
        return taken;
    }

    /**
     * Ends the live connections of {@code contact:<id>} or {@code user:<id>}, after the change that took their
     * access away. Best effort: REST refuses them already, and their token runs out within five minutes.
     */
    public void disconnect(String subject) {
        if (!configured()) {
            return;
        }
        try {
            JsonNode reply = call("/api/disconnect",
                    Map.of("user", subject, "disconnect", Map.of("code", REVOKED, "reason", "revoked")));
            if (reply.has("error")) {
                LOG.warn("Centrifugo did not disconnect a client: {}", reply.path("error"));
            }
        } catch (RuntimeException e) {
            LOG.warn("Centrifugo did not disconnect a client: {}", e.getMessage());
        }
    }

    private JsonNode call(String path, Object body) {
        return json.readTree(api.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(body)).retrieve().body(String.class));
    }
}
