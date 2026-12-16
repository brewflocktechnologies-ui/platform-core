package com.brewflock.platformservice.chat.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class SecretsTest {

    private static final UUID TENANT = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Test
    void widgetKeyIsTheTenantAndAUuidV7() {
        String key = Secrets.widgetKey(TENANT);

        assertThat(key).startsWith(TENANT + ".");
        UUID part = UUID.fromString(key.substring(TENANT.toString().length() + 1));
        assertThat(part.version()).isEqualTo(7);
        assertThat(part.variant()).isEqualTo(2);
        assertThat(Secrets.tenantOf(key)).contains(TENANT);
    }

    @Test
    void widgetKeysFollowCreationOrderAndDiffer() throws InterruptedException {
        String first = Secrets.widgetKey(TENANT);
        Thread.sleep(2);
        String second = Secrets.widgetKey(TENANT);

        assertThat(second).isNotEqualTo(first);
        assertThat(second.compareTo(first)).isPositive();
    }

    @Test
    void sessionTokensKeepTheirOldFormatAndOldKeysStillParse() {
        String token = Secrets.create(TENANT);

        assertThat(token).matches(TENANT + "\\.[A-Za-z0-9_-]{43}");
        assertThat(Secrets.tenantOf(token)).contains(TENANT);
        assertThat(Secrets.tenantOf(TENANT + ".x")).isEmpty();
        assertThat(Secrets.tenantOf(null)).isEmpty();
    }
}
