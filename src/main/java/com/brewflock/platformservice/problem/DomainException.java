package com.brewflock.platformservice.problem;

/** A domain rule refused the request. The message is safe to show to the caller. */
public final class DomainException extends RuntimeException {

    public enum Kind { NOT_FOUND, CONFLICT, DENIED, UNPROCESSABLE, UNAUTHENTICATED, TOO_LARGE, RATE_LIMITED, UNAVAILABLE }

    private final Kind kind;

    private final String code;

    public DomainException(Kind kind, String message) {
        this(kind, null, message);
    }

    /** {@code code} is a stable name clients may branch on; it goes out as the problem's {@code code}. */
    public DomainException(Kind kind, String code, String message) {
        super(message);
        this.kind = kind;
        this.code = code;
    }

    public String code() {
        return code;
    }

    public Kind kind() {
        return kind;
    }
}
