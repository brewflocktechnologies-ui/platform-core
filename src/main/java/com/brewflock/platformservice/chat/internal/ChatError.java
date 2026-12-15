package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.problem.DomainException.Kind;

/** The stable codes of the chat contract: {@code CHAT_} plus the constant's name. */
public enum ChatError {
    SESSION_INVALID(Kind.UNAUTHENTICATED, "The chat session is not valid"),
    SIGN_IN_REQUIRED(Kind.UNAUTHENTICATED, "Sign in to chat here"),
    FORBIDDEN(Kind.DENIED, "Access denied"),
    NOT_ENABLED(Kind.DENIED, "Chat is not enabled"),
    ORIGIN_NOT_ALLOWED(Kind.DENIED, "This origin is not allowed"),
    NOT_ASSIGNED(Kind.DENIED, "The conversation is not assigned to you"),
    NOT_FOUND(Kind.NOT_FOUND, "Not found"),
    WIDGET_NOT_AVAILABLE(Kind.NOT_FOUND, "The chat widget is not available"),
    IDEMPOTENCY_CONFLICT(Kind.CONFLICT, "This clientMessageId was used for another message"),
    CONVERSATION_CLOSED(Kind.CONFLICT, "The conversation is closed"),
    TOO_MANY_OPEN_CONVERSATIONS(Kind.CONFLICT, "Too many open conversations"),
    SITE_BUSY(Kind.RATE_LIMITED, "Too many new conversations here just now: try again shortly"),
    INBOX_CODE_TAKEN(Kind.CONFLICT, "The inbox code is taken"),
    BUSY(Kind.CONFLICT, "Changed by someone else: try again"),
    MESSAGE_TOO_LARGE(Kind.TOO_LARGE, "A message is at most 8192 bytes"),
    CURSOR_OUT_OF_RANGE(Kind.UNPROCESSABLE, "There is no such message yet"),
    INBOX_NOT_AVAILABLE(Kind.UNPROCESSABLE, "The inbox is not available"),
    AGENT_INVALID(Kind.UNPROCESSABLE, "Not an agent of this workspace"),
    AGENT_NOT_ELIGIBLE(Kind.CONFLICT, "You cannot take this now"),
    CAPACITY_UNAVAILABLE(Kind.CONFLICT, "You have no free slot"),
    QUEUE_ENTRY_NOT_WAITING(Kind.CONFLICT, "No longer waiting"),
    OFFER_EXPIRED(Kind.CONFLICT, "The offer has expired"),
    ASSIGNMENT_STATE_CONFLICT(Kind.CONFLICT, "The assignment is no longer offered"),
    REALTIME_UNAVAILABLE(Kind.UNAVAILABLE, "Live updates are not available");

    private final Kind kind;
    private final String message;

    ChatError(Kind kind, String message) {
        this.kind = kind;
        this.message = message;
    }

    public DomainException refuse() {
        return new DomainException(kind, "CHAT_" + name(), message);
    }
}
