package com.brewflock.platformservice.chat.internal;

/** The caller is not allowed to act on this conversation or has no valid identity. */
class ChatForbiddenException extends RuntimeException {
    ChatForbiddenException(String message) {
        super(message);
    }
}
