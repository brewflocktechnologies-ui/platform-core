package com.brewflock.platformservice.chat;

import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NATS and Centrifugo configured but not there, from start-up on, with the workers running. The context is
 * closed afterwards, so that they do not work on other tests' data.
 */
@TestPropertySource(properties = {"app.chat.workers-enabled=true", "app.chat.nats.url=nats://localhost:1",
        "app.chat.centrifugo.api-url=http://localhost:1", "app.chat.centrifugo.api-key=unused",
        "app.chat.centrifugo.token-secret=it-token-secret-of-at-least-32-bytes",
        "app.chat.centrifugo.public-url=ws://localhost:1/connection/websocket"})
@DirtiesContext
class ChatWithoutServersIT extends ChatIT {

    @Test
    void theApplicationStartsAndServesChat() throws InterruptedException {
        String session = visitor();
        String id = conversation(session);
        assertThat(widget("POST", "/conversations/" + id + "/messages", session,
                message(UUID.randomUUID(), "anyone?")).status()).isEqualTo(201);
        assertThat(widget("POST", "/realtime/token", session, null).status()).isEqualTo(200);
        // Long enough for the relay to have tried
        Thread.sleep(2000);

        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND (status <> 'PENDING' OR attempts <> 0)", tenant)).isZero();
        assertThat(send("GET", "/actuator/health/readiness", null).status()).isEqualTo(200);
        assertThat(widget("GET", "/conversations/" + id + "/messages?afterSeq=0", session, null).items()).hasSize(2);
        assertThat(widget("POST", "/session/revoke", session, null).status()).isEqualTo(204);
    }
}
