# Phase 6A gap analysis

| Needed | Gap | Where |
|---|---|---|
| Unleash with own database, credentials, tokens, health, route | nothing | platform-infra; database in platform-db |
| Plan contents | only human chat mapped | platform-db dml V10.1 |
| A permission to change support settings | none | platform-db dml V11.1 |
| Assigning a plan | no way | platform-core: admin endpoint |
| Entitlement resolution, overrides, subscription state | none | platform-core module `entitlement` |
| Rollout flags, effective access, support mode | none | platform-core module `feature` |
