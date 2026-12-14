package com.brewflock.platformservice.tenancy.internal.domain;

/** A rule of the tenancy domain refused the request. The message is safe to show. */
public final class TenancyException extends RuntimeException {

    public enum Kind { NOT_FOUND, CONFLICT, DENIED, UNPROCESSABLE }

    private final Kind kind;

    public TenancyException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
