package com.brewflock.platformservice.chat.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Widget keys and session tokens: {@code <tenantId>.<256 random bits>}. The prefix only says which tenant to
 * look in; row-level security then finds nothing for a forged one (adr-001).
 */
public final class Secrets {

    private static final Pattern FORMAT =
            Pattern.compile("([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.[A-Za-z0-9_-]{43}");

    public static String create(UUID tenantId) {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return tenantId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    /** Empty for anything that is not such a value, missing included. */
    public static Optional<UUID> tenantOf(String value) {
        if (value == null) {
            return Optional.empty();
        }
        var match = FORMAT.matcher(value);
        return match.matches() ? Optional.of(UUID.fromString(match.group(1))) : Optional.empty();
    }

    public static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Secrets() {
    }
}
