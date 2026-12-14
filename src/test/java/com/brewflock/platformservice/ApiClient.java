package com.brewflock.platformservice;

import org.springframework.boot.json.JsonParserFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

/** The calls integration tests make to the running application: sign in, create a tenant, call. */
public final class ApiClient {

    public record Person(String token, String userId) {
    }

    public record Reply(int status, Map<String, Object> body, String text) {
        public String string(String field) {
            return String.valueOf(body.get(field));
        }
    }

    private final HttpClient http = HttpClient.newHttpClient();
    private final int port;

    public ApiClient(int port) {
        this.port = port;
    }

    public Person person(String... realmRoles) {
        String token = TestIssuer.token("person-" + UUID.randomUUID(), realmRoles);
        Reply me = call("GET", "/api/v1/me", new Person(token, null), null, null);
        return new Person(token, me.string("userId"));
    }

    public String tenantOwnedBy(Person platformAdmin, Person owner) {
        String body = "{\"tenantKey\":\"t-" + UUID.randomUUID().toString().substring(0, 20)
                + "\",\"name\":\"T\",\"ownerUserId\":\"" + owner.userId() + "\"}";
        Reply reply = send(request("POST", "/api/v1/tenants", platformAdmin, null, body)
                .header("Idempotency-Key", "key-" + UUID.randomUUID()).build());
        if (reply.status() != 201) {
            throw new IllegalStateException("No tenant: " + reply.status() + " " + reply.text());
        }
        return reply.string("id");
    }

    public Reply call(String method, String path, Person as, String tenantId, String body) {
        return send(request(method, path, as, tenantId, body).build());
    }

    private HttpRequest.Builder request(String method, String path, Person as, String tenantId, String body) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + as.token())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (tenantId != null) {
            request.header("X-Tenant-ID", tenantId);
        }
        return request;
    }

    private Reply send(HttpRequest request) {
        HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        return new Reply(response.statusCode(),
                text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of(), text);
    }
}
