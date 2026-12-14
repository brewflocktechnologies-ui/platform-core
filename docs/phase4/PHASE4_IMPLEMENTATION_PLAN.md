# Phase 4 plan and decisions

## Decided by the owner
| Question | Decision |
|---|---|
| Who creates, suspends and reactivates tenants | Keycloak realm role `platform-admin`; an administrator names the first owner |
| How the application role writes `tenant` | Same role, with RLS on `tenant`: a row is writable only when its id is the transaction's tenant |
| Ordinary members | New role `TENANT_MEMBER` (`tenant.read`) |

## Decided during design
| Decision | Why |
|---|---|
| A user's own memberships and tenants are readable through `app.user_id`, only while no tenant is set, and never writable | Answers D-A without weakening tenant scope |
| Administrator paths name the tenant (`/api/v1/tenants/{id}`); members use `/api/v1/tenant` and `/api/v1/memberships` with `X-Tenant-ID` | Two different authorities, two path trees |
| Membership checked in the database on every request, inside the transaction that does the work | Revocation and suspension apply at once |
| Changes within a tenant lock the tenant row | Makes the last-owner rule safe under concurrency |
| `Idempotency-Key` stored per caller with a hash of the request | Same request returns the same tenant; a different one is refused |
| Owners are made, changed and removed only with `tenant.manage` | An administrator of a tenant cannot take it over |
| A member is added by platform user id and must have signed in | E-mail is not unique and may be unverified; invitations are not in scope |
| `JdbcClient`, not JPA, in `tenancy` | Explicit SQL under row-level security, no entities to expose, no reflection hints |
| The outbox is written, not published | NATS is out of scope; D-C is decided with the publisher |
| `ARCHIVED` and `DELETED` have no transition | Nothing asks for them |
| Errors are RFC 9457, including 401 and 403 from the security chain | Phase 4 standard; changes the Phase 3 error body |

Order: platform-db migrations, platform-core module and tests, Keycloak role, Bruno, review.
