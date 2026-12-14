package com.brewflock.platformservice.feature.internal;

import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.Metadata;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.Value;
import io.getunleash.DefaultUnleash;
import io.getunleash.Unleash;
import io.getunleash.UnleashContext;
import io.getunleash.util.UnleashConfig;

/**
 * OpenFeature over the official Unleash SDK. Only boolean flags are used. The SDK keeps the last flags it
 * fetched (also in a backup file), so a lost connection changes nothing; a flag it has never seen gives the
 * caller's default. Nothing blocks on the server.
 */
class UnleashFeatureProvider implements FeatureProvider {

    private final Unleash unleash;

    UnleashFeatureProvider(String url, String token, long refreshSeconds, String backupFile) {
        var config = UnleashConfig.builder()
                .appName("platform-core")
                .unleashAPI(url)
                .apiKey(token)
                .fetchTogglesInterval(refreshSeconds)
                .synchronousFetchOnInitialisation(false);
        if (!backupFile.isBlank()) {
            config.backupFile(backupFile);
        }
        this.unleash = new DefaultUnleash(config.build());
    }

    @Override
    public Metadata getMetadata() {
        return () -> "unleash";
    }

    @Override
    public ProviderEvaluation<Boolean> getBooleanEvaluation(String key, Boolean defaultValue,
                                                            EvaluationContext context) {
        var target = UnleashContext.builder().userId(context.getTargetingKey());
        context.asMap().forEach((name, value) -> target.addProperty(name, value.asString()));
        return ProviderEvaluation.<Boolean>builder()
                .value(unleash.isEnabled(key, target.build(), defaultValue))
                .build();
    }

    @Override
    public ProviderEvaluation<String> getStringEvaluation(String key, String defaultValue, EvaluationContext context) {
        return ProviderEvaluation.<String>builder().value(defaultValue).build();
    }

    @Override
    public ProviderEvaluation<Integer> getIntegerEvaluation(String key, Integer defaultValue,
                                                            EvaluationContext context) {
        return ProviderEvaluation.<Integer>builder().value(defaultValue).build();
    }

    @Override
    public ProviderEvaluation<Double> getDoubleEvaluation(String key, Double defaultValue, EvaluationContext context) {
        return ProviderEvaluation.<Double>builder().value(defaultValue).build();
    }

    @Override
    public ProviderEvaluation<Value> getObjectEvaluation(String key, Value defaultValue, EvaluationContext context) {
        return ProviderEvaluation.<Value>builder().value(defaultValue).build();
    }

    @Override
    public void shutdown() {
        unleash.shutdown();
    }
}
