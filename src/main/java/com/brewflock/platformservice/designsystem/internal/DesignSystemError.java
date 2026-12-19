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
    DRAFT_TOO_LARGE(Kind.TOO_LARGE, "The draft is larger than 256 KiB"),
    VERSION_NOT_FOUND(Kind.NOT_FOUND, "No such version"),
    VERSION_EXISTS(Kind.CONFLICT, "That version is already published"),
    VERSION_UNPUBLISHED(Kind.CONFLICT, "That version is not published"),
    FONT_INVALID(Kind.UNPROCESSABLE, "The file is not a WOFF2 font"),
    FONT_TOO_LARGE(Kind.TOO_LARGE, "A font is at most 2 MiB"),
    FONT_QUOTA(Kind.CONFLICT, "A tenant may keep 10 fonts of 10 MiB in all"),
    FONT_NOT_FOUND(Kind.NOT_FOUND, "No such font"),
    FONT_PUBLISHED(Kind.CONFLICT, "A published font is named by published versions and cannot be removed"),
    FONT_MISSING(Kind.UNPROCESSABLE, "A font named for publishing was never uploaded or was removed"),
    BAD_IDEMPOTENCY_KEY(Kind.UNPROCESSABLE, "The Idempotency-Key must be 8 to 128 characters"),
    ARTIFACT_INVALID(Kind.UNPROCESSABLE, "An artifact or the input is not valid JSON where JSON is required"),
    ARTIFACT_TOO_LARGE(Kind.TOO_LARGE, "An artifact is larger than 1 MiB or the input larger than 256 KiB"),
    WIDGET_INVALID(Kind.UNPROCESSABLE, "The widget settings are not valid attributes: names data-..., string values");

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
