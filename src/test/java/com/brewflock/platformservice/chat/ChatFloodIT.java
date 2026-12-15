package com.brewflock.platformservice.chat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** What anonymous visitors of one widget site can open in a while is bounded. */
@TestPropertySource(properties = "app.chat.anonymous-limit=2")
class ChatFloodIT extends ChatIT {

    @Test
    void anonymousVisitorsOfASiteShareOneLimit() {
        String first = visitor();
        UUID command = UUID.randomUUID();
        assertThat(widget("POST", "/conversations", first, message(command, "one")).status()).isEqualTo(201);
        conversation(visitor());

        Reply refused = widget("POST", "/conversations", visitor(), message(UUID.randomUUID(), "three"));

        assertThat(refused.status()).as(refused.text()).isEqualTo(429);
        assertThat(refused.string("code")).isEqualTo("CHAT_SITE_BUSY");
        // A replay is not a new conversation
        assertThat(widget("POST", "/conversations", first, message(command, "one")).status()).isEqualTo(200);
        // Another site has its own limit, and a signed-in customer none
        String other = site(workspace, inbox, true).string("publicKey");
        conversation(bootstrap(other, null, null).string("sessionToken"));
        conversation(bootstrap(widgetKey, null, api.person()).string("sessionToken"));
        // The window moves on
        admin.update("UPDATE platform.chat_conversation SET created_at = now() - interval '2 minutes' "
                + "WHERE tenant_id = ?::uuid", tenant);
        conversation(visitor());
    }
}
