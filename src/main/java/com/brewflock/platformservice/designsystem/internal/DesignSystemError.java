package com.brewflock.platformservice.designsystem.internal;

import com.brewflock.platformservice.problem.DomainException;
import com.brewflock.platformservice.problem.DomainException.Kind;

/** Refusals of the design-system module; the code is stable for clients. */
enum DesignSystemError {
    NOT_AVAILABLE(Kind.DENIED, "The design studio is not available to this tenant"),
    NOT_FOUND(Kind.NOT_FOUND, "No such design system"),
    EXISTS(Kind.CONFLICT, "That design system already exists"),
    INVALID_ID(Kind.UNPROCESSABLE, "The id must be the tenant key, or the tenant key, two hyphens and a name"),
    CONFIRM(Kind.UNPROCESSABLE, "Repeat the design system id in confirm to remove it"),
    DRAFT_TOO_LARGE(Kind.TOO_LARGE, "The draft is larger than 256 KiB");

    private final Kind kind;
    private final String message;

    DesignSystemError(Kind kind, String message) {
        this.kind = kind;
        this.message = message;
    }

    DomainException refuse() {
        return new DomainException(kind, "DESIGN_" + name(), message);
    }
}
