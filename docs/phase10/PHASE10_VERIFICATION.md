# Phase 10 verification (PRODUCTOPS-39)

2026-12-16, local platform, branch `story/PRODUCTOPS-39` in platform-core, platform-agentweb,
platform-widget and platform-infra (before they were committed). Only what was run is listed as passed.

Bruno and the burst load test ran before the review fixes and were not repeated after them; the other checks were.

## Automated

| Check | Result |
|---|---|
| platform-core `mvn clean verify`, then `mvn verify` | 60 unit and 142 integration tests, 0 failures, 0 skipped. Includes `ModularityTest`, `ChatRlsIT` (`rls.sql`, `chat_rls.sql`), `ChatRaceIT`, `ChatRealtimeIT`, `ChatOutboxIT`, `ChatIsolationIT` |
| platform-core native image | builds, readiness 200 behind the gateway, connects to NATS |
| agentweb | type check, lint, format pass; 176 unit and 84 browser tests (mock data) pass |
| widget | unit tests and build pass; `test:live` against the real stack 3 passed |
| Bruno `Chat` | 86 of 86 requests, 144 of 144 assertions |
| `scripts/verify-local.sh --persistence` | all checks passed, NATS kept its stream and messages |
| `tests/compose-config.sh` | passed (includes the stage overlay's configuration) |

## Load: 50 customers, 10 agents, capacity 3, 60 sockets

| | k6 (`tests/k6/run.mjs`, arrivals over 5 s) | burst (`tests/chat-load/chat-load.mjs`) |
|---|---|---|
| 30 handled, 20 waiting | yes | yes |
| Over capacity, assigned twice | none | none |
| Lost or doubled messages | none, after each customer reconnected once | none |
| Send p95 (target < 300 ms) | 10 ms | 37 ms |
| Queue to offer p95 (target < 1 s) | 481 ms | **1453 ms, missed** |

The burst miss is the known one (`docs/chat/TEST_REPORT.md`): each agent holds one pending offer at a time, so a burst
queues offers behind each other. Not changed in Phase 10; it needs the owner's decision.

## Failure recovery (`dev-tools/verification/chat-recovery.mjs`)

All 23 checks passed (the script now waits for its own setup events before stopping NATS; without that it failed
when the outbox had not yet relayed them): a message is stored with NATS down and its event drains afterwards; with Centrifugo down REST
catches up and the socket reconnects; the application and database restarts lose nothing; all database invariants
hold (counters, capacity, one assignment and queue entry per conversation, gapless sequences, no dead event).

## Dashboard on the real stack (scripted browser)

| Check | Result |
|---|---|
| An offer card appears on a page other than the Inbox | pass |
| Accepting it there takes the conversation | pass |
| A tab reporting `hidden` is still offered work after 60 s (lease 45 s) | pass |
| A supervisor receives `queue.changed` | pass |

## Not verified

- A tab the browser really freezes or discards, and real timer throttling over hours (`hidden` was simulated).
- A Centrifugo outage longer than 20 minutes (the drop and its counter are unit tested).
- Stage: nothing was deployed; the overlay has never run on a server.
- platform-core CI (`PLATFORM_DB_TOKEN` is still not set).
- "Load earlier messages" scrolling in a browser with a long thread.
- Decline, expiry, claim and transfer were run through tests and Bruno, not clicked in the browser.
