# Phase 3 gap analysis

| Needed | Gap | Where |
|---|---|---|
| Resource server, issuer and audience validation | none present | platform-core |
| Access tokens only | Keycloak ID tokens carry the same issuer and audience | platform-core (`typ` check) |
| Identity mapping and provisioning | no identity module | platform-core |
| `GET /api/v1/me` | `/api/**` denied | platform-core |
| Keys reachable from the host | Java on Windows does not resolve `*.localhost` | platform-infra: publish Keycloak on `127.0.0.1:8180` (local only) |
| Tables | none: PRODUCTOPS-9 provides them | platform-db |

No conflict between the work item and the repositories that needs an architecture stop. Out of scope, as the work item says: tenant membership, OpenFGA authorization, `/api/v1/me/tenants`, chat and AI.
