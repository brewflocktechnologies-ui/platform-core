package com.brewflock.platformservice.problem;

/** A domain rule refused the request. The message is safe to show to the caller. */
public final class DomainException extends RuntimeException {

    public enum Kind { NOT_FOUND, CONFLICT, DENIED, UNPROCESSABLE }

    private final Kind kind;

    public DomainException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
