# Architecture gap analysis

| Required | Found |
|---|---|
| One Spring Boot Modulith application, no extra services | met; `ModularityTest` passes |
| Clear repository ownership, no Flyway in platform-core | met |
| One identity provider, one tenancy schema | met |
| OpenFGA running | **deviation**: switched off by the owner's decision on 2026-12-14; own `authorization` profile, no code uses it |
| Every table tenant-scoped with RLS (platform contract) | **deviation**: `tenant` (finding M4), users, identities and reference tables are global |
| Automated isolation tests | was missing; `platform-db/db/tests/rls.sql` added to CI |
| CI for platform-core and platform-infra | missing (M7) |
