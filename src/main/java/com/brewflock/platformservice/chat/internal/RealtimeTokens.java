package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AllocationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Signs Centrifugo connection tokens (HS256 JWT). The "channels" claim subscribes the connection on
 * the server side, so a browser cannot subscribe to anything that is not listed here.
 */
@Component
class RealtimeTokens {
    static final int LIFETIME_SECONDS = 600;

    private final ChatProperties properties;
    private final ObjectMapper json;

    RealtimeTokens(ChatProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    String sign(String subject, List<String> channels) {
        String secret = properties.centrifugoTokenSecret();
        if (secret == null || secret.isBlank()) {
            throw new AllocationException("Realtime is not configured");
        }
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", subject);
        claims.put("exp", Instant.now().getEpochSecond() + LIFETIME_SECONDS);
        claims.put("channels", channels);
        String unsigned = encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encode(json.writeValueAsBytes(claims));
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return unsigned + "." + encode(mac.doFinal(unsigned.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
