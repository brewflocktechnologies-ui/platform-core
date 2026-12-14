package com.brewflock.platformservice.chat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Sending, sequence, idempotency, size, history and the read cursor. */
class ChatMessageIT extends ChatIT {

    @Test
    void concurrentSendsGetUniqueSequenceNumbersInOrder() {
        String session = visitor();
        String messages = "/conversations/" + conversation(session) + "/messages";

        var replies = together(10, i -> widget("POST", messages, session, message(UUID.randomUUID(), "m" + i)));

        assertThat(replies).allSatisfy(reply -> assertThat(reply.status()).as(reply.text()).isEqualTo(201));
        assertThat(replies).extracting(reply -> Long.parseLong(reply.string("seq")))
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(2, 11).boxed().toList());
        Reply history = widget("GET", messages, session, null);
        assertThat(seqs(history)).containsExactlyElementsOf(LongStream.rangeClosed(1, 11).boxed().toList());
        assertThat(history.string("lastMessageSeq")).isEqualTo("11");
    }

    @Test
    void aRepeatedSendReturnsTheOriginalAndAChangedOneIsRefused() {
        String session = visitor();
        String messages = "/conversations/" + conversation(session) + "/messages";
        UUID id = UUID.randomUUID();

        var replies = together(10, i -> widget("POST", messages, session, message(id, "once")));

        assertThat(replies).extracting(Reply::status).containsOnly(200, 201).filteredOn(s -> s == 201).hasSize(1);
        assertThat(replies).extracting(reply -> reply.string("id")).containsOnly(replies.getFirst().string("id"));
        Reply changed = widget("POST", messages, session, message(id, "twice"));
        assertThat(changed.status()).isEqualTo(409);
        assertThat(changed.string("code")).isEqualTo("CHAT_IDEMPOTENCY_CONFLICT");
        assertThat(count("SELECT count(*) FROM platform.chat_message WHERE tenant_id = ?::uuid", tenant))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM platform.chat_outbox WHERE tenant_id = ?::uuid "
                + "AND event_type = 'message.created'", tenant)).isEqualTo(2);
    }

    @Test
    void aBodyIsUpTo8192BytesOfRealText() {
        String session = visitor();
        String messages = "/conversations/" + conversation(session) + "/messages";
        String full = "é".repeat(4096);

        assertThat(widget("POST", messages, session, message(UUID.randomUUID(), full)).string("body"))
                .isEqualTo(full);
        Reply tooLarge = widget("POST", messages, session, message(UUID.randomUUID(), full + "a"));
        assertThat(tooLarge.status()).isEqualTo(413);
        assertThat(tooLarge.string("code")).isEqualTo("CHAT_MESSAGE_TOO_LARGE");
        assertThat(widget("POST", "/conversations", session, message(UUID.randomUUID(), full + "a")).status())
                .isEqualTo(413);
        for (String invalid : new String[] {"", "   ", "\\n\\t", "a\\u0000b"}) {
            assertThat(widget("POST", messages, session, message(UUID.randomUUID(), invalid)).status())
                    .as(invalid).isEqualTo(400);
        }
        assertThat(widget("POST", messages, session, message(UUID.randomUUID(), "two\\nlines")).status())
                .isEqualTo(201);
        assertThat(widget("POST", messages, session, "{\"body\":\"no id\"}").status()).isEqualTo(400);
    }

    @Test
    void historyPagesByTheSequenceInBothDirections() {
        String session = visitor();
        String messages = "/conversations/" + conversation(session) + "/messages";
        for (int i = 2; i <= 6; i++) {
            widget("POST", messages, session, message(UUID.randomUUID(), "m" + i));
        }

        assertPage(widget("GET", messages + "?limit=2", session, null), true, 5, 6);
        assertPage(widget("GET", messages + "?beforeSeq=5&limit=2", session, null), true, 3, 4);
        assertPage(widget("GET", messages + "?beforeSeq=3", session, null), false, 1, 2);
        assertPage(widget("GET", messages + "?afterSeq=2&limit=2", session, null), true, 3, 4);
        assertPage(widget("GET", messages + "?afterSeq=4", session, null), false, 5, 6);
        assertPage(widget("GET", messages + "?afterSeq=6", session, null), false);
        for (String invalid : List.of("?afterSeq=1&beforeSeq=4", "?limit=0", "?limit=101", "?afterSeq=-1")) {
            assertThat(widget("GET", messages + invalid, session, null).status()).as(invalid).isEqualTo(400);
        }
    }

    @Test
    void theReadCursorOnlyMovesForwardAndNeverPastTheLastMessage() {
        String session = visitor();
        String id = conversation(session);
        widget("POST", "/conversations/" + id + "/messages", session, message(UUID.randomUUID(), "two"));
        String cursor = "/conversations/" + id + "/read-cursor";
        assertThat(widget("GET", "/conversations/" + id, session, null).body().get("myLastReadSeq")).isNull();

        assertThat(widget("PUT", cursor, session, "{\"lastReadSeq\":2}").string("lastReadSeq")).isEqualTo("2");
        assertThat(widget("PUT", cursor, session, "{\"lastReadSeq\":1}").string("lastReadSeq")).isEqualTo("2");
        Reply ahead = widget("PUT", cursor, session, "{\"lastReadSeq\":3}");
        assertThat(ahead.status()).isEqualTo(422);
        assertThat(ahead.string("code")).isEqualTo("CHAT_CURSOR_OUT_OF_RANGE");
        assertThat(widget("PUT", cursor, session, "{\"lastReadSeq\":-1}").status()).isEqualTo(400);
        assertThat(widget("PUT", cursor, session, "{}").status()).isEqualTo(400);
        assertThat(widget("GET", "/conversations/" + id, session, null).string("myLastReadSeq")).isEqualTo("2");
    }

    private static List<Long> seqs(Reply page) {
        return page.items().stream().map(item -> ((Number) item.get("seq")).longValue()).toList();
    }

    private static void assertPage(Reply page, boolean hasMore, long... seqs) {
        assertThat(seqs(page)).containsExactlyElementsOf(LongStream.of(seqs).boxed().toList());
        assertThat(page.body()).containsEntry("hasMore", hasMore);
    }
}
