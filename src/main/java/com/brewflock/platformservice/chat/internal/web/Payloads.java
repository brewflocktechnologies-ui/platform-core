package com.brewflock.platformservice.chat.internal.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The request bodies of chat, and what its controllers share. */
final class Payloads {

    // PostgreSQL text cannot hold U+0000
    static final String TEXT = "[^\\x00]*";
    // Possessive, so linear: whitespace, then the first visible character, then the rest. A pattern that may
    // backtrack over that split takes quadratic time on a long body ending in U+0000
    static final String NOT_BLANK_TEXT = "\\s*+[^\\x00\\s][^\\x00]*+";
    // scheme://host[:port] as a browser sends it in Origin: lower case, no path, no wildcard
    static final String ORIGIN = "https?://(\\[[0-9a-f:]+]|[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?)(:[0-9]{1,5})?";

    record Items<T>(List<T> items) {
    }

    record CreateInbox(@NotNull @Pattern(regexp = "[a-z0-9-]{2,40}") String code,
                       @NotBlank @Size(max = 100) @Pattern(regexp = TEXT) String name) {
    }

    record UpdateInbox(@Size(max = 100) @Pattern(regexp = NOT_BLANK_TEXT) String name,
                       @Pattern(regexp = "ACTIVE|INACTIVE") String status) {
    }

    record CreateSite(@NotNull UUID inboxId, @NotBlank @Size(max = 100) @Pattern(regexp = TEXT) String name,
                      @NotNull @Size(min = 1, max = 20) List<@NotNull @Pattern(regexp = ORIGIN) String> allowedOrigins,
                      @NotNull Boolean allowAnonymous) {
    }

    record UpdateSite(@Size(max = 100) @Pattern(regexp = NOT_BLANK_TEXT) String name,
                      @Size(min = 1, max = 20) List<@NotNull @Pattern(regexp = ORIGIN) String> allowedOrigins,
                      Boolean allowAnonymous, Boolean enabled) {
    }

    record Bootstrap(@NotBlank @Size(max = 100) String widgetKey,
                     @Size(max = 80) @Pattern(regexp = TEXT) String displayName) {
    }

    record NewConversation(@NotNull UUID clientMessageId,
                           @NotNull @Pattern(regexp = NOT_BLANK_TEXT) String body,
                           @Size(max = 200) @Pattern(regexp = TEXT) String subject) {
    }

    record NewMessage(@NotNull UUID clientMessageId, @NotNull @Pattern(regexp = NOT_BLANK_TEXT) String body) {
    }

    record NewReadCursor(@NotNull @Min(0) Long lastReadSeq) {
    }

    record NewDeliveredCursor(@NotNull @Min(0) Long lastDeliveredSeq) {
    }

    record TypingSignal(@NotNull Boolean typing) {
    }

    record AgentStatus(@NotNull @Pattern(regexp = "AVAILABLE|BUSY|AWAY|BREAK|OFFLINE") String status) {
    }

    record AgentCapacity(@NotNull @Min(0) @Max(50) Integer maxConcurrent) {
    }

    record InboxMembership(@NotNull Boolean enabled) {
    }

    record Transfer(@NotNull UUID toInboxId) {
    }

    record NewWidgetConfig(@NotNull Map<String, JsonNode> attributes) {

        private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("data-[a-z0-9-]{1,60}");
        // These say where the widget is and who it is for: the page's snippet decides them
        private static final Set<String> SNIPPET_ONLY =
                Set.of("data-widget-key", "data-api", "data-system", "data-mode", "data-dir");

        /**
         * The attributes as text, or 400. Structure only: the widget checks every value itself and drops what it
         * does not know.
         */
        Map<String, String> checked() {
            require(attributes.size() <= 150, "At most 150 attributes");
            var checked = new LinkedHashMap<String, String>();
            attributes.forEach((name, value) -> {
                require(NAME.matcher(name).matches() && !SNIPPET_ONLY.contains(name), "Not a settable attribute name");
                require(value.isString(), "An attribute's value is a string");
                String text = value.stringValue();
                // jsonb holds neither U+0000 nor half a surrogate pair
                require(text.length() <= 2048 && text.indexOf(0) < 0
                        && StandardCharsets.UTF_8.newEncoder().canEncode(text), "Not a valid attribute value");
                checked.put(name, text);
            });
            require(JsonMapper.shared().writeValueAsString(checked).getBytes(StandardCharsets.UTF_8).length <= 16384,
                    "At most 16 KiB of attributes");
            return checked;
        }

        private static void require(boolean holds, String otherwise) {
            if (!holds) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
            }
        }
    }

    static void oneDirection(Long beforeSeq, Long afterSeq) {
        if (beforeSeq != null && afterSeq != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give beforeSeq or afterSeq, not both");
        }
    }

    /** 201 for something new, 200 for the replay of an earlier request. */
    static <T> ResponseEntity<T> createdOrReplayed(T body, boolean created) {
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(body);
    }

    private Payloads() {
    }
}
