# Phase 10 implementation plan (PRODUCTOPS-39)

Gap ids refer to `PHASE10GAPANALYSIS.md`. Branch `story/PRODUCTOPS-39` in every repository touched: from
`origin/dev`, except platform-widget (`origin/main`). No new service, no replaced UI, no edit of an applied migration.

## Approaches

| | What | Trade-off |
|---|---|---|
| **A. Close the gaps (recommended)** | keep chat V1 and fix G-01 to G-13 and G-21 | smallest change; every step has a test |
| B. Build the ticket as written | new attempts and receipts tables, reworked pipeline and allocation | duplicates working, gated code; high regression risk |

## Decisions needed before coding

| ID | Question | Recommendation |
|---|---|---|
| Q-1 | Add a consumer receipts table (G-07)? | No. A push only says "fetch", and repeats are already harmless. Record given-up deliveries with a log and metric instead, so platform-db needs no change |
| Q-2 | Should an agent with the dashboard open on any page, or in a background tab, receive offers (G-01)? | Yes while the status is AVAILABLE, with the offer card and chime app-wide |
| Q-3 | Live updates for supervisors who are not agents (G-05)? | Yes: core issues a token with the workspace's inbox channels to `chat.supervise` |

## Steps, in order

| # | Repository | Work | Done when |
|---|---|---|---|
| 0 | core, infra | Skills for NATS, Centrifugo, allocation, realtime frontend and k6, from the real code | each names real files and commands |
| 1 | agentweb | Heartbeat in the app shell for enrolled agents, timer in a Web Worker so a hidden tab is not throttled past the lease; offer card app-wide (G-01) | e2e: offer arrives on another page and in a hidden tab |
| 2 | core | Metric and log when a delivery is given up; redelivery budget covering a longer outage; `correlation_id`; stream limits updated on start (G-06, G-08, G-09) | ITs: outage longer than the old budget; poison message is terminated and counted |
| 3 | core | Supervisor realtime token (G-05, if Q-3) | `ChatRealtimeIT`: supervisor allowed, other workspace refused |
| 4 | agentweb | Refetch on resubscribe, load earlier messages, supervisor live view (G-03 to G-05) | unit and e2e |
| 5 | widget | "Waiting for an agent" and "An agent joined" (G-02); check what core sends before showing a name | unit and `e2e/live.spec.ts` |
| 6 | infra | Realtime runbook with replay steps (core already has `chat-recovery.mjs` for the outage test), `verify-local.sh --persistence` covers both, stage settings and metrics (configuration only, not deployed) (G-10, G-12) | scripts exit 0 locally, stage compose config valid |
| 7 | infra | k6: 50 customers, 10 agents, capacity 3, 60 sockets, with thresholds that fail the run; reconnect case (G-11, G-13) | recorded results, misses shown |
| 8 | all | `mvn clean verify`, frontend checks, `rls.sql`, `chat_rls.sql`, Bruno, k6, outage demo | `PHASE10_VERIFICATION.md` with real output |
| 9 | all | Independent security and architecture review; fix Critical and High; rerun | `PHASE10_REVIEW.md`, `PHASE10_DEFINITION_OF_DONE.md` |

Review gates: now (Q-1 to Q-3), after step 5 (behaviour), and before any pull request merges.

Merge order: platform-core, then platform-agentweb and platform-widget; platform-infra independently.
