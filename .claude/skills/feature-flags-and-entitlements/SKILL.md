---
name: feature-flags-and-entitlements
description: Use when adding a capability, plan, feature flag or support mode in platform-core, when something a tenant should or should not have behaves wrongly, when a flag change does not arrive, or before gating a new feature.
---

# Gating a feature

Three separate questions, all of them:

1. **Permission** (may this user do it): `authorization`.
2. **Entitlement** (has the tenant bought it): `EntitlementService`, from PostgreSQL.
3. **Rollout** (is it switched on): a flag through OpenFeature.

`FeatureAccessService` answers 2 and 3 together. Never gate on a flag alone.

## Adding a capability

Migration in `platform-db` (`capability`, `plan_capability`), a value in `entitlement.Capability`, a fallback in `feature.internal.RolloutFlags` (off unless it is core), the flag in `platform-infra/scripts/unleash-flags.sh`, a test per plan.

## Rules

- Build the evaluation context per call from the verified tenant. No global context.
- A failed lookup throws; never default an entitlement to allowed.
- The application holds Unleash's backend token only. Admin tokens stay in platform-infra.

## A flag change does not arrive

The application refreshes every `UNLEASH_REFRESH_SECONDS` (10). Check the flag is switched in the right Unleash environment (`development` locally), that `UNLEASH_URL` and `UNLEASH_API_TOKEN` are set, and remember that without the server the last fetched state stays.
