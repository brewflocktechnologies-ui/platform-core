# Phase 7 end-to-end report

From an empty environment: stack up, migrations validated, native application started, sign-in through Keycloak,
platform identity, two or more tenants, organizations, workspaces and memberships, allowed and denied access,
revocation with immediate denial, Starter, Professional and Enterprise capabilities, a flag unable to grant an
unpaid capability, support modes, row-level security, Modulith verification, then restart and persistence: passed.

Recovery: application, Keycloak, database, Unleash, Valkey and SeaweedFS each stopped or restarted; the API
recovered without intervention. Without the database a read is refused; without Unleash, Valkey or SeaweedFS the
API keeps answering.

Seen once and not reproduced: in one reliability run all ten concurrent creations answered 401, during a run
that was delayed by several minutes. The three full runs after it passed that check.
