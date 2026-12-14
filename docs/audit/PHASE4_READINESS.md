# Phase 4 readiness

## Decision: CONDITIONAL PASS

No open Critical or High finding. The mandatory security and functional gates that are in scope pass. Phase 4 may begin **only with the owner's explicit approval**, after the pull requests are merged and their CI checks are green.

| Gate | Verdict | Note |
|---|---|---|
| Phase 1 infrastructure | conditional | OpenFGA switched off by the owner, so not verified; M6 |
| Phase 2 database | conditional | isolation passes; M3, M4, M5 |
| Phase 3 identity | pass | |
| Bruno and local end to end | pass | |

## Conditions

| Finding | Owner | When |
|---|---|---|
| OpenFGA: turn on (`--profile authorization`) and verify | platform owner | before the authorization part of Phase 4 |
| M4 tenant RLS, M5 role scope | platform owner | first Phase 4 migration |
| M3 migration role | platform owner | before any Stage deployment |
| M6 NATS authentication | platform owner | before the first publisher |
| M7 CI for core and infra | platform owner | during Phase 4 |

Low findings are listed in `SECURITY_REVIEW.md`.
