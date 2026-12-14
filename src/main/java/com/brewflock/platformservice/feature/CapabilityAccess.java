package com.brewflock.platformservice.feature;

/** {@code allowed} is both: a rollout flag can never give what the tenant has not bought. */
public record CapabilityAccess(String capability, boolean entitled, boolean rolledOut, boolean allowed) {
}
