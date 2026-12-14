package com.brewflock.platformservice.chat.internal.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** The patterns that run on a body before anyone is authorized. */
class PayloadsTest {

    @Test
    void textIsNotBlankAndHasNoNul() {
        Pattern pattern = Pattern.compile(Payloads.NOT_BLANK_TEXT);
        for (String accepted : new String[] {"a", "  a  ", "\n\ta b\n", "é", " "}) {
            assertThat(pattern.matcher(accepted).matches()).as(accepted).isTrue();
        }
        for (String refused : new String[] {"", " ", "\n\t ", "a\0", "\0a", " \0 "}) {
            assertThat(pattern.matcher(refused).matches()).as(refused).isFalse();
        }
    }

    @Test
    void aHugeRefusedBodyIsRefusedInLinearTime() {
        for (String body : new String[] {"a".repeat(1_000_000) + "\0", " ".repeat(1_000_000) + "\0"}) {
            for (String regex : new String[] {Payloads.NOT_BLANK_TEXT, Payloads.TEXT}) {
                Pattern pattern = Pattern.compile(regex);
                assertThat(assertTimeoutPreemptively(Duration.ofSeconds(2),
                        () -> pattern.matcher(body).matches())).isFalse();
            }
        }
    }
}
