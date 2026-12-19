package com.brewflock.platformservice.feature.internal;

import com.brewflock.platformservice.entitlement.Capability;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.ImmutableContext;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.OpenFeatureAPI;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The rollout switches. The context is built for each evaluation from the verified tenant: nothing about a
 * tenant is kept globally.
 */
@Component
class RolloutFlags {

    private final FeatureProvider provider;
    private final Client client;

    RolloutFlags(@org.springframework.beans.factory.annotation.Value("${app.flags.unleash-url:}") String url,
                 @org.springframework.beans.factory.annotation.Value("${app.flags.unleash-token:}") String token,
                 @org.springframework.beans.factory.annotation.Value("${app.flags.refresh-seconds:10}") long refresh,
                 @org.springframework.beans.factory.annotation.Value("${app.flags.backup-file:}") String backupFile) {
        // Without a server every flag answers its default
        this.provider = url.isBlank() ? new NoOpProvider() : new UnleashFeatureProvider(url, token, refresh, backupFile);
        // A domain of its own per instance, so that two application contexts never share a provider
        String domain = "platform-core-" + UUID.randomUUID();
        OpenFeatureAPI.getInstance().setProvider(domain, provider);
        this.client = OpenFeatureAPI.getInstance().getClient(domain);
    }

    boolean rolledOut(Capability capability, UUID tenantId, String plan) {
        var context = new ImmutableContext(tenantId.toString(),
                Map.of("tenantId", new dev.openfeature.sdk.Value(tenantId.toString()),
                        "plan", new dev.openfeature.sdk.Value(plan)));
        return client.getBooleanValue(flag(capability), fallback(capability), context);
    }

    static String flag(Capability capability) {
        return "capability." + capability.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * What applies to a flag that was never fetched: the core product on, everything newer off. The design studio is
     * on too: it needs the entitlement as well, and its flag is a switch to turn it off.
     */
    static boolean fallback(Capability capability) {
        return capability == Capability.HUMAN_CHAT || capability == Capability.DESIGN_STUDIO;
    }

    @PreDestroy
    void close() {
        provider.shutdown();
    }
}
