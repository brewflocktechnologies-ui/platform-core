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
 * Widget keys and session tokens, both {@code <tenantId>.<random part>}. The prefix only says which tenant to
 * look in; row-level security then finds nothing for a forged one (adr-001).
 *
 * <p>A session token is a credential: its random part is 256 random bits ({@link #create}). A widget key is
 * configuration, not a credential (the site's allowed origins decide who may use it), so its part is a UUID v7
 * ({@link #widgetKey}): shorter, and in creation order. Keys made before this change keep working.
 */
public final class Secrets {

    private static final Pattern FORMAT =
            Pattern.compile("([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.(?:[A-Za-z0-9_-]{43}|[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})");

    public static String create(UUID tenantId) {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return tenantId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    /** A widget key: the tenant, a dot and a UUID v7. */
    public static String widgetKey(UUID tenantId) {
        return tenantId + "." + uuidV7();
    }

    /** RFC 9562 UUID v7: 48 bits of Unix milliseconds, then random bits with the version and variant set. */
    static UUID uuidV7() {
        var random = new SecureRandom();
        long msb = (System.currentTimeMillis() << 16) | 0x7000L | (random.nextLong() & 0x0FFFL);
        long lsb = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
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
