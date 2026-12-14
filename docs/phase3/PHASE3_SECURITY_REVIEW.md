# Phase 3 independent security review, 2026-12-14

Static review by a separate agent that did not write the code. **No Critical or High finding; no authentication bypass found.**

| # | Severity | Finding | Outcome |
|---|---|---|---|
| 1 | Medium | A blank `OIDC_AUDIENCE` switched the audience check off | Fixed: audience is not configurable |
| 2 | Medium | Token checks tested only by a skippable database test | Partly fixed: `AccessTokenConfigTest` needs no database. Issuer, audience and expiry still need `mvn verify`, and the repo has no CI workflow |
| 3 | Low | A sign-in race logged the token subject | Fixed and checked: that Hibernate logger is off |
| 4 | Low | A race inside a caller's transaction would return 500 | Fixed: provisioning runs in its own transaction |
| 5 | Low | Profile data frozen at first sign-in | Accepted, documented |
| 6 | Low | Compose fixed the key URL | Fixed: `OIDC_JWKS_URI_DOCKER` overrides it |

The fixes were verified by rerunning all tests, not by a second review.
