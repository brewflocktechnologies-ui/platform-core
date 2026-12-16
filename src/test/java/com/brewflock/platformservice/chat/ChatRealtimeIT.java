package com.brewflock.platformservice.chat;

import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo;
import com.brewflock.platformservice.chat.internal.realtime.Centrifugo.Publication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.json.JsonParserFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** What browsers get: a token, the pushes of their own channels and nothing else. */
class ChatRealtimeIT extends ChatEventsIT {

    @Autowired
    Centrifugo centrifugo;

    private final List<Client> clients = new ArrayList<>();

    @AfterEach
    void closeClients() {
        clients.forEach(client -> client.socket.abort());
    }

    @Test
    void theTokenNamesTheCallersChannelsForFiveMinutes() {
        Person agent = agent(1);
        String session = visitor();
        String contact = one("SELECT id::text FROM platform.chat_contact WHERE tenant_id = ?::uuid", tenant);

        Reply customer = widget("POST", "/realtime/token", session, null);
        assertThat(customer.status()).as(customer.text()).isEqualTo(200);
        assertThat(customer.body().get("channels"))
                .isEqualTo(List.of("chat:tenant:" + tenant + ":contact:" + contact));
        assertThat(customer.string("endpoint")).isEqualTo(websocket());
        Map<String, Object> claims = claims(customer.string("token"));
        assertThat(claims.get("sub")).isEqualTo("contact:" + contact);
        assertThat(((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue())
                .isEqualTo(300);
        assertThat(Instant.parse(customer.string("expiresAt")).getEpochSecond())
                .isEqualTo(((Number) claims.get("exp")).longValue());

        Reply own = ok(agentToken(agent));
        assertThat(own.body().get("channels")).isEqualTo(List.of("chat:tenant:" + tenant + ":agent:" + agent.userId(),
                "chat:tenant:" + tenant + ":inbox:" + inbox));
        assertThat(claims(own.string("token")).get("sub")).isEqualTo("user:" + agent.userId());

        refused(agentToken(member(workspace, "MEMBER")), 404, "CHAT_NOT_FOUND");
        refused(send("POST", WIDGET + "/realtime/token", null, "Origin", "https://evil.example",
                "X-Chat-Session", session), 403, "CHAT_ORIGIN_NOT_ALLOWED");
        refused(send("POST", WIDGET + "/realtime/token", null, "Origin", SHOP), 401, "CHAT_SESSION_INVALID");
        // Out of the workspace: the inbox is left out at once
        admin.update("UPDATE platform.workspace_membership SET status = 'REVOKED' WHERE tenant_id = ?::uuid "
                + "AND user_id = ?::uuid", tenant, agent.userId());
        assertThat(ok(agentToken(agent)).body().get("channels"))
                .isEqualTo(List.of("chat:tenant:" + tenant + ":agent:" + agent.userId()));
    }

    @Test
    void aSupervisorWhoIsNoAgentFollowsTheInboxesOfTheirWorkspaces() {
        inbox(workspace(), "other");

        Reply token = ok(agentToken(member(workspace, "ADMIN")));

        assertThat(token.body().get("channels")).isEqualTo(List.of("chat:tenant:" + tenant + ":inbox:" + inbox));
    }

    @Test
    void eachClientGetsTheEventsOfItsOwnChannelsOnly() {
        Person agent = agent(1);
        String vera = visitor();
        String other = visitor();
        Client customer = connect(customerToken(vera));
        Client bystander = connect(customerToken(other));
        Client staff = connect(agentToken(agent));

        String id = conversation(vera);
        ok(accept(agent, offered(id)));
        assertThat(staff("POST", chat(workspace, "/conversations/" + id + "/messages"), agent,
                message(UUID.randomUUID(), "secret answer")).status()).isEqualTo(201);
        relayAll();

        until(consumer::tick, () -> customer.has("message.created", id) && staff.has("assignment.offered", id)
                && staff.has("queue.changed", id) && staff.has("assignment.accepted", id));
        assertThat(customer.has("conversation.updated", id)).isTrue();
        assertThat(customer.types()).doesNotContain("assignment.offered", "queue.changed");
        assertThat(customer.pushes).allSatisfy(push -> {
            assertThat(push.channel()).contains(":contact:");
            assertThat(push.data().keySet()).isSubsetOf("eventId", "type", "conversationId", "seq", "messageId",
                    "inboxId", "assignmentId");
        });
        assertThat(customer.frames).noneMatch(frame -> frame.contains("secret answer"));
        assertThat(bystander.pushes).isEmpty();

        // Nobody subscribes to anything themselves, not even to another channel of the same tenant
        customer.send("{\"id\":2,\"subscribe\":{\"channel\":\"chat:tenant:" + tenant + ":inbox:" + inbox + "\"}}");
        until(() -> { }, () -> customer.frames.stream().anyMatch(frame -> frame.contains("\"id\":2")));
        assertThat(customer.frames).filteredOn(frame -> frame.contains("\"id\":2"))
                .allMatch(frame -> frame.contains("\"code\":103"));
    }

    @Test
    void aRepeatedEventIsPushedOnce() {
        String session = visitor();
        Client customer = connect(customerToken(session));
        String channel = customer.channels.getFirst();
        String eventId = UUID.randomUUID().toString();
        var publication = new Publication(channel, Map.of("eventId", eventId, "type", "message.created"));

        assertThat(centrifugo.publish(eventId, List.of(publication))).isTrue();
        assertThat(centrifugo.publish(eventId, List.of(publication))).isTrue();
        var last = new Publication(channel, Map.of("eventId", "last", "type", "conversation.updated"));
        assertThat(centrifugo.publish(UUID.randomUUID().toString(), List.of(last))).isTrue();

        until(() -> { }, () -> customer.types().contains("conversation.updated"));
        assertThat(customer.types()).containsExactly("message.created", "conversation.updated");
        assertThat(centrifugo.publish(eventId, List.of(new Publication("nowhere:1", Map.of())))).isFalse();
    }

    @Test
    void whileCentrifugoIsDownMessagesPersistAndAreDeliveredAfterwards() {
        String session = visitor();
        String id = conversation(session);
        Client customer = connect(customerToken(session));
        relayAll();
        until(consumer::tick, () -> customer.has("conversation.updated", id));
        CENTRIFUGO_PROXY.down();

        Reply sent = widget("POST", "/conversations/" + id + "/messages", session,
                message(UUID.randomUUID(), "while it was down"));
        assertThat(sent.status()).isEqualTo(201);
        relayAll();
        consumer.tick();
        consumer.tick();

        assertThat(customer.has("message.created", id, 2)).isFalse();
        assertThat(widget("GET", "/conversations/" + id + "/messages?afterSeq=1", session, null).items())
                .extracting(item -> item.get("body")).containsExactly("while it was down");

        CENTRIFUGO_PROXY.up();
        until(consumer::tick, () -> customer.has("message.created", id, 2));
    }

    @Test
    void revokingASessionAndLeavingAnInboxDisconnect() {
        Person agent = agent(1);
        String session = visitor();
        Client customer = connect(customerToken(session));
        Client staff = connect(agentToken(agent));

        assertThat(widget("POST", "/session/revoke", session, null).status()).isEqualTo(204);
        until(() -> { }, () -> customer.closed != 0);
        assertThat(customer.closed).isEqualTo(4000);
        assertThat(staff.closed).isZero();

        join(agent, inbox, false);
        until(() -> { }, () -> staff.closed != 0);
        assertThat(staff.closed).isEqualTo(4000);
        assertThat(ok(agentToken(agent)).body().get("channels"))
                .isEqualTo(List.of("chat:tenant:" + tenant + ":agent:" + agent.userId()));
    }

    @Test
    void theDisconnectingRequestsSucceedWithCentrifugoDown() {
        Person agent = agent(1);
        String session = visitor();
        CENTRIFUGO_PROXY.down();

        assertThat(widget("POST", "/session/revoke", session, null).status()).isEqualTo(204);
        join(agent, inbox, false);
        // A token is signed here, not fetched from Centrifugo
        assertThat(ok(agentToken(agent)).string("token")).isNotBlank();
    }

    // ---- a Centrifugo client ----

    record Push(String channel, Map<String, Object> data) {
    }

    /** Centrifugo's JSON protocol over a WebSocket: connect with the token, answer pings, keep what arrives. */
    final class Client implements WebSocket.Listener {

        final List<String> frames = new CopyOnWriteArrayList<>();
        final List<Push> pushes = new CopyOnWriteArrayList<>();
        final List<String> channels;
        volatile int closed;
        WebSocket socket;
        private final StringBuilder part = new StringBuilder();

        @SuppressWarnings("unchecked")
        private Client(Reply token) {
            channels = (List<String>) token.body().get("channels");
        }

        void send(String frame) {
            socket.sendText(frame, true).join();
        }

        List<Object> types() {
            return pushes.stream().map(push -> push.data().get("type")).toList();
        }

        boolean has(String type, String conversation) {
            return pushes.stream().anyMatch(push -> type.equals(push.data().get("type"))
                    && conversation.equals(push.data().get("conversationId")));
        }

        boolean has(String type, String conversation, long seq) {
            return pushes.stream().anyMatch(push -> type.equals(push.data().get("type"))
                    && conversation.equals(push.data().get("conversationId"))
                    && push.data().get("seq") instanceof Number number && number.longValue() == seq);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            part.append(data);
            if (last) {
                part.toString().lines().filter(line -> !line.isBlank()).forEach(this::received);
                part.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        @SuppressWarnings("unchecked")
        private void received(String line) {
            if (line.equals("{}")) {
                socket.sendText("{}", true);
                return;
            }
            frames.add(line);
            if (JsonParserFactory.getJsonParser().parseMap(line).get("push") instanceof Map<?, ?> push
                    && push.get("pub") instanceof Map<?, ?> publication) {
                pushes.add(new Push((String) push.get("channel"), (Map<String, Object>) publication.get("data")));
            }
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closed = statusCode;
            return null;
        }
    }

    /** Connected, and subscribed by the server to exactly the channels of the token. */
    private Client connect(Reply token) {
        assertThat(token.status()).as(token.text()).isEqualTo(200);
        var client = new Client(token);
        client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(token.string("endpoint")), client).join();
        clients.add(client);
        client.send("{\"id\":1,\"connect\":{\"token\":\"" + token.string("token") + "\"}}");
        until(() -> { }, () -> !client.frames.isEmpty());
        Map<?, ?> connected = (Map<?, ?>) JsonParserFactory.getJsonParser().parseMap(client.frames.getFirst())
                .get("connect");
        assertThat(connected).as(client.frames.getFirst()).isNotNull();
        assertThat(((Map<?, ?>) connected.get("subs")).keySet().stream().map(String::valueOf))
                .containsExactlyInAnyOrderElementsOf(client.channels);
        return client;
    }

    private Reply customerToken(String session) {
        return widget("POST", "/realtime/token", session, null);
    }

    private Reply agentToken(Person agent) {
        return staff("POST", ME + "/realtime/token", agent, null);
    }

    private static Map<String, Object> claims(String token) {
        return JsonParserFactory.getJsonParser().parseMap(
                new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8));
    }
}
