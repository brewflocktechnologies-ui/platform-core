# Phase 4 gap analysis

| Needed | Gap | Where |
|---|---|---|
| Create and change tenants with the application role | no INSERT or UPDATE on `tenant`; no RLS on it (audit M4) | platform-db |
| List a user's tenants before one is selected | policies show nothing without a tenant | platform-db |
| Role of the right level on memberships (audit M5) | not enforced | platform-db |
| Idempotent creation | nowhere to keep a key | platform-db |
| Member role | missing reference data | platform-db |
| Platform provisioning authority | no administrator role | platform-infra, platform-core |
| Tenancy module, context, APIs, problem details | none | platform-core |
