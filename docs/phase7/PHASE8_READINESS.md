# Phase 8 readiness

Ready to build on locally: identity, tenancy, authorization, entitlements and flags.

Before chat code:
- gate each action on `FeatureAccessService` `allowed`, not on the stored support mode (finding 9);
- add rate and size limits at the gateway, and size the connection pool (finding 2);
- add CI that runs `mvn verify` with platform-db and fails rather than skips (finding 4).

Before any stage deployment: a real run of the stage files, backups (finding 5), migrations as
`platform_migrator` (finding 6).
