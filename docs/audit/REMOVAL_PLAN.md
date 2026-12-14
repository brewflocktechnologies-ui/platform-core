# Removal and refactoring plan

1. New module `authorization` with one public contract, `AuthorizationService`; `tenancy` and `organization` ask it instead of evaluating themselves. It only reads, inside the caller's tenant transaction, and denies when nothing can be read.
2. No behaviour change: the existing tests must pass unchanged; a permission matrix test is added.
3. platform-infra: delete the two services, the profile, port, variables, scripts, model file and checks; record it in an ADR.
4. platform-db: `vendor-databases.sql` creates only Keycloak's database. No migration: nothing in the application schema changes.
5. Keep all data. Document the orphaned database and role.
6. Regression of Phases 1-5, contract check, end to end on the native build, independent review, verdict.
