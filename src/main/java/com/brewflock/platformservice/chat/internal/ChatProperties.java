package com.brewflock.platformservice.chat.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param localIdentities       accept the X-Agent-Id header as an agent's identity. Local development only.
 * @param natsUrl               blank disables the outbox relay and consumer; events then stay in the outbox
 * @param centrifugoApiUrl      base URL of Centrifugo's server API
 * @param centrifugoApiKey      key for that API
 * @param centrifugoTokenSecret HMAC secret shared with Centrifugo to sign connection tokens
 * @param simulatorDir          folder with the browser simulators; blank serves nothing
 */
@ConfigurationProperties("app.chat")
record ChatProperties(boolean localIdentities, String natsUrl, String centrifugoApiUrl, String centrifugoApiKey,
                      String centrifugoTokenSecret, String simulatorDir) {

    boolean realtimeEnabled() {
        return natsUrl != null && !natsUrl.isBlank();
    }
}
