# Phase 7 baseline (PRODUCTOPS-15), 2026-12-15

Starting point: `main` of platform-db (PR 12), platform-infra (PR 9) and platform-core (PR 12).

| Area | What exists |
|---|---|
| Application | 8 Modulith packages: config, identity, tenancy, organization, authorization, entitlement, feature, problem |
| Contract | `docs/openapi.yaml`, 44 operations |
| Database | 68 ddl and 11 dml migrations, 21 tables |
| Tests | 43 unit, 41 integration (PostgreSQL 18 and Unleash Testcontainers) |
| Bruno | 110 requests in 6 folders |
| Local stack | Postgres, Traefik, Keycloak, Unleash, Valkey, SeaweedFS, NATS, Centrifugo, monitoring |

The local environment was rebuilt from nothing: every database backed up (restore tested: 43 tenants, 2 users), ten
Docker volumes deleted with approval, then started with `up-local.sh --all` and a freshly built native image.
