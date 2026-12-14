# ADR-001: Entitlements in PostgreSQL, rollout in Unleash

Date: 2026-12-15. Status: accepted (PRODUCTOPS-14).

**Decision.** What a tenant has bought comes only from `subscription`, `plan_capability` and `tenant_capability_override`, read under row-level security. Unleash holds rollout switches only, reached through OpenFeature. Effective access is both, for an active member of an active tenant. Permissions remain a separate check.

**Consequences.** A flag can switch a paid capability off, never an unpaid one on. Unleash can be down without affecting entitlements. Flags are not a security control. Another flag system can replace Unleash behind OpenFeature.
