# Phase 6A implementation report (PRODUCTOPS-14), 2026-12-15

| Delivered | Where |
|---|---|
| Unleash 8.4.0: own database and role, secrets, health check, local route, persistence, flag script; stage without a gateway route or admin token | platform-infra, profile `flags`; database in platform-db |
| Plan contents, `support.manage` permission | platform-db dml V10.1, V11.1 |
| Entitlement resolution: subscription state, plan, overrides; admin plan API | module `entitlement` |
| OpenFeature 1.23.0 with a provider over the Unleash SDK 12.3.3; per-request tenant context | `feature.internal` |
| `FeatureAccessService`; capability, entitlement and support-mode APIs | module `feature` |
| Contract, decision record, skill, Bruno folder `Features` | `docs/openapi.yaml`, `ADR-001-entitlements-and-rollout.md`, `.claude/skills` |

Decisions: `PHASE6A_IMPLEMENTATION_PLAN.md`. Existing skills were reused and one added; no new agents; one independent reviewer subagent ran.

## Limits
- Capability overrides have no API: they are set in the database.
- Nothing yet refuses an action because a capability is missing, except choosing a support mode; chat and AI do not exist.
- A plan change does not alter a stored support mode: it is reported as not usable.
- `limit_value` on plans and overrides is not read.
- Flags are targeted by tenant id and plan only.
