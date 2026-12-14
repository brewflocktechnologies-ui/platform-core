package com.brewflock.platformservice.identity;

import java.util.UUID;

/** A person known to the platform, whatever tenant they act for. Holds no token claims. */
public record IdentityPrincipal(UUID userId, String displayName, String email, String status) {
}
