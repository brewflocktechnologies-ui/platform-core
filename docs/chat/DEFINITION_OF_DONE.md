# Chat V1 definition of done

2026-12-15. Revisions: `platform-db` 3f65025, `platform-core` 3aea456, `platform-infra` 23c3054. Figures are in
`TEST_REPORT.md`. "Gate" = run at this gate; "E2E" = recorded by the end-to-end run of the same day. Test classes
are under `src/test/java`; all ran green at the gate.

Rerun 2026-12-15 after the review fixes (uncommitted changes on top of those revisions): `mvn clean verify` 50 + 124,
skipped 0; `rls.sql` and `chat_rls.sql` exit 0 on a disposable database; `V41.1` and `V42.1` applied locally; native
image rebuilt, readiness 200; Bruno `Chat` 86/86 requests, 144/144 assertions. Nothing else was rerun.

## Every platform-core package

| # | Criterion | State | Evidence |
|---|---|---|---|
| A1 | All tests pass, no IT skipped | MET | Gate `mvn clean verify`: 50 + 123, skipped 0 |
| A2 | Module boundaries; nothing depends on chat | MET | `ModularityTest`; no import of `chat` from another package |
| A3 | Served API equals the contract | MET | `TenancyIT.theApiMatchesItsContract` |
| A4 | Native image builds, is healthy behind the gateway, answers | MET | readiness 200; Gate Bruno `Chat` 86/86 |
| A5 | No schema change, no in-process state, only jnats added | MET | diff: no SQL, `pom.xml` adds `jnats` only; no in-memory maps in `chat`. The review's two indexes are platform-db's |

## CHAT-02

| # | Criterion | State | Evidence |
|---|---|---|---|
| 02.1 | RLS on every chat table; one readable exception | MET | `ChatRlsIT` |
| 02.2 | platform-db's guard passes | MET | Gate `rls.sql`, `chat_rls.sql` |
| 02.3 | Setup needs configure per workspace; codes, origins | MET | `ChatSetupIT` |
| 02.4 | Bootstrap cases | MET | `ChatWidgetSessionIT` |
| 02.5 | Widget chain without CSRF or cookie; staff unchanged | MET | `SecurityConfigTest`, `ChatWidgetSessionIT.aSessionWorksOnlyFromTheSitesOriginsAndNeedsNoCookie` |
| 02.6 | Atomic, replay-safe create; open limit | MET | `ChatConversationIT` (`nothingIsLeftWhenAPartFails`, `theSameCreateInParallel...`, `aContactHasAtMostFive...`) |
| 02.7 | Sequences, replay, conflict, body limits | MET | `ChatMessageIT` |
| 02.8 | Keyset history, read cursor | MET | `ChatMessageIT` |
| 02.9 | Other contact and other tenant refused | MET | `ChatIsolationIT` |
| 02.10 | Entitlement or flag off refuses | MET | `ChatConversationIT` with `UnleashServer` |
| 02.11 | CI exists, fails without platform-db | MET | `.github/workflows/ci.yml`, `PlatformDatabase` (`CI=true`); green run not seen (O11) |

## CHAT-03

| # | Criterion | State | Evidence |
|---|---|---|---|
| 03.1 | Transitions move all records together | MET | `ChatAssignmentIT` |
| 03.2 | 50 / 10 / 3 / 5 dispatchers: 30 and 20 | MET | `ChatRaceIT.capacityHoldsWith...` |
| 03.3 | Races, 100 iterations, one winner | MET | `ChatRaceIT` |
| 03.4 | Other workspace and removed membership refused | MET | `ChatIsolationIT`, `ChatWorkforceIT` |
| 03.5 | Lowered capacity keeps assignments | MET | `ChatWorkforceIT.loweringCapacity...` |
| 03.6 | Wrong counter reported, not repaired | MET | `ChatWorkforceIT.aWrongCounter...` |
| 03.7 | One session expires / all expire | MET | `ChatWorkforceIT.oneLiveSession...` |
| 03.8 | Supervisor frees an offline agent's work | MET | `ChatAssignmentIT.aSupervisorFrees...` |
| 03.9 | Closed refuses send; no reopen | MET | `ChatAssignmentIT.anOfferIsAccepted...` |
| 03.10 | Lost wakeup | MET | `ChatPendingWorkIT.workProducedDuringARearmStaysDue` |
| 03.11 | Workers off; two instances | MET | `ChatRaceIT.twoInstancesRunTheirWorkers...` |

## CHAT-04

| # | Criterion | State | Evidence |
|---|---|---|---|
| 04.1 | Every change writes its event, ids only | MET | `ChatOutboxIT`, `ChatAssignmentIT`, `ChatWorkforceIT` |
| 04.2 | NATS down: PENDING, no attempt spent, drains | MET | `ChatOutboxIT.whileNatsIsDown...` |
| 04.3 | Republish gives one realtime effect | MET DIFFERENTLY | shown in two halves: the stream drops the copy (`ChatOutboxIT`), Centrifugo drops a repeated `eventId` (`ChatRealtimeIT.aRepeatedEventIsPushedOnce`) |
| 04.4 | Two tenants relayed as `platform_app` | MET | `ChatOutboxIT.theEventsOfEveryTenantAreRelayed`, `ChatRlsIT` |
| 04.5 | Own channels only; no client subscription | MET | `ChatRealtimeIT` |
| 04.6 | Centrifugo down: persist, catch up | MET | `ChatRealtimeIT.whileCentrifugoIsDown...` |
| 04.7 | Session revoke and inbox disable disconnect | MET DIFFERENTLY | "inbox disable" is removing an agent from an inbox; disabling a whole inbox or site disconnects nobody |
| 04.8 | Serves without NATS and Centrifugo | MET | `ChatWithoutServersIT` |
| 04.9 | Native image publishes, consumes, broadcasts | MET | E2E browser run: live pushes on the container stack |

## CHAT-05

| # | Criterion | State | Evidence |
|---|---|---|---|
| 05.1 | Compose valid | MET | Gate `compose-config.sh` 26/26 |
| 05.2 | Stack healthy, unauthenticated NATS refused | MET | Gate `verify-local.sh` |
| 05.3 | Setup through public APIs, twice | MET | Gate `chat-setup.mjs` twice; no SQL in it |
| 05.4 | Pages complete the whole flow with live pushes | MET DIFFERENTLY | scripted Playwright, 47/47, not by hand; log and screenshots are in a temporary folder, not in the test reports |
| 05.5 | Markup rendered as text; no simulator in base or stage | MET | Gate browser check (customer page), E2E both pages, `compose-config.sh` |
| 05.6 | 429 and 413, host and container routes | NOT VERIFIED | container routes: met at the gate. Host routes: configured, never exercised |
| 05.7 | Load assertions; p95 reported, a miss shown | MET DIFFERENTLY | all assertions passed (E2E); queue-to-offer target **missed** (1177 to 1562 ms) |

## CHAT-06 and overall

| # | Criterion | State | Evidence |
|---|---|---|---|
| O1 | All of the above on the final revisions | NOT VERIFIED | revisions recorded above; 05.6 is not complete, and load, browser and recovery runs predate the commit (same content) |
| O2 | Bruno chat and existing folders | MET | Gate: five folders; E2E: `Identity`, `Identity blocked` |
| O3 | Hostile requests refused, no 5xx | MET | Gate `probe.mjs` |
| O4 | Answers match the contract | MET | Gate `contract-check.mjs` |
| O5 | Reliability checks pass | MET | E2E `reliability.mjs` (not repeated) |
| O6 | Outages and restarts lose nothing | MET | E2E `chat-recovery.mjs`; Gate invariants |
| O7 | No token or body in logs, events, metrics | MET | Gate log search; `ChatOutboxIT` payloads; metric tags carry no data |
| O8 | Coverage and static analysis | NOT VERIFIED | not run |
| O9 | Independent security and architecture review | MET | `SECURITY_REVIEW.md` (database, security/architecture): findings fixed, two Medium accepted as open. The last two fixes (dispatcher for unavailable tenants, V41.1/V42.1) are **not** independently reviewed |
| O10 | No `.env`, token or build output in a diff | MET | Gate `git status` and diff search, three repositories |
| O11 | CI green on the pull requests | NOT MET | platform-db green; platform-core fails at checkout: the secret `PLATFORM_DB_TOKEN` is not set |
| O12 | Human approval | MET | the owner accepted the CONDITIONAL PASS on 2026-12-15 |

## Design tests T-01..T-26

| Line | State | Evidence |
|---|---|---|
| In V1: T-01 to 19, 21, 22, 26 | MET | the classes above; T-26 by `chat-recovery.mjs` |
| Changed: T-12, 18, 20, 24 | MET DIFFERENTLY | as the plan says: disconnect plus 5 minute token; log and metric, no audit row; no publisher role; closed stays closed |
| Not in V1: T-23, T-25 | MET | nothing claimed; no notes, no workspace transfer |

## Verdict: CONDITIONAL PASS, accepted by the owner on 2026-12-15

49 MET, 5 MET DIFFERENTLY, 1 NOT MET, 3 NOT VERIFIED. No open defect fails a criterion; it works on the local
platform. It is **not** releasable to a server until:

1. An independent look at the last two fixes, and the owner's acceptance of the open items in `SECURITY_REVIEW.md`.
2. CI green (set the secret, after the chat migrations are on `platform-db` `dev`), and coverage and analysis run (O8).
3. Host-route limits exercised (05.6).
