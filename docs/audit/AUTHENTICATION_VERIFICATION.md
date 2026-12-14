# Authentication and identity verification (Phase 3)

## Automated: `mvn clean verify`, PASS, 38 tests, 0 skipped
31 unit (filter chains, token type, Modulith, wiring) and 7 in `IdentityIT` on the real schema as `platform_app`: missing, garbled, expired, not-yet-valid, wrong issuer, wrong audience, ID token, unsigned and forged tokens (401), another authentication scheme (401), suspended user (403), 12 concurrent first calls create one user, unverified e-mail not stored, no DELETE right.

## Against the running application and local Keycloak (JVM)
| Check | Result |
|---|---|
| First and repeated `/api/v1/me` | 200, same identity |
| After restarting the application | same identity; 1 user, 1 identity, 0 memberships |
| No token, tampered signature, ID token, refresh token | 401 |
| Suspended and deleted user | 403 |
| Logs | no tokens, no authorization headers or secrets, no errors |

The native container passed the same flow during PRODUCTOPS-7; the image was not rebuilt on Docker Desktop (no application code changed since).
