# Phase 10 gap analysis (PRODUCTOPS-39)

From code inspection on 2026-12-16 (see `PHASE10_BASELINE.md`). Requirements not listed here are present; the gate
still has to re-run their tests.

## Affects users today

| ID | Gap | Evidence |
|---|---|---|
| G-01 | An agent stops receiving offers when the Inbox is not on screen or the tab is hidden: the heartbeat runs only in the Inbox and pauses when hidden, the lease is 45 s, and only connected agents are offered work | agentweb `features/inbox/InboxWork.vue`, `queries/chatWork.ts` (`startHeartbeat`); core `Dispatcher.java` |
| G-02 | The customer is told neither "waiting for an agent" nor "an agent joined"; the state is computed and never shown | widget `chat/bridge.ts`, `panel/panel.ts` |
| G-03 | Agents cannot load older messages; the supervisor thread is one page of 100 | agentweb `queries/chatWork.ts`, `api/areas/chatSupervise.ts` |
| G-04 | No refetch when a dashboard socket resubscribes; a missed event waits for the 30 s poll | agentweb `useRealtime.ts` |
| G-05 | A supervisor who is not an agent gets no live updates, only 10 s polling | agentweb `useRealtime.ts`; core issues agent tokens only |

## Reliability and operations

| ID | Gap | Evidence |
|---|---|---|
| G-06 | After 10 deliveries (about 3 min of Centrifugo outage) a notification is dropped with no record, metric or replay. Clients still recover over REST | `RealtimeConsumer.java`, `NatsGateway.java` |
| G-07 | No consumer receipts table; duplicates are stopped by the NATS window, the Centrifugo key and the client's `eventId` check | platform-db, `Centrifugo.java` |
| G-08 | `correlation_id` is never written; outbox `last_error_code` is only an exception class name | `Outbox.java`, `OutboxRelay.java` |
| G-09 | Stream limits are not applied to an existing stream | `NatsGateway.java` |
| G-10 | No realtime runbook in platform-infra, and its `verify-local.sh --persistence` skips NATS and Centrifugo. An outage test exists in platform-core (`dev-tools/verification/chat-recovery.mjs`), to be reused and re-run | platform-infra |
| G-11 | No k6 tests | platform-infra |
| G-12 | Stage has no chat or platform-core settings and no NATS or Centrifugo metrics; never run | `compose.stage.yaml`, `env/stage.env.example` |
| G-13 | Latency targets in the load script never fail the run; queue-to-offer p95 < 1 s was missed (1.2 to 1.6 s) | `chat-load.mjs`, `docs/chat/TEST_REPORT.md` |

## Carried over, smaller

| ID | Gap | Proposal |
|---|---|---|
| G-14 | Only the last decliner is remembered, and ranked last rather than excluded | keep: excluding can strand a conversation with a single agent |
| G-15 | Only `max_concurrent` is configurable; no per-inbox capacity | keep for Phase 10 |
| G-16 | A wrong agent counter is reported, not repaired | keep: owner decision in `docs/chat/DECISIONS.md` |
| G-17 | Published outbox rows are never purged | out of scope: retention is deferred |
| G-18 | No disconnect on membership removal or tenant suspension (5 min token) | accepted for V1; list in the security review |
| G-19 | Local Centrifugo `allowed_origins` is `*` | accepted: widget sites are unknown to it, connections need a signed token |
| G-20 | CI for platform-core fails at checkout (`PLATFORM_DB_TOKEN` not set) | owner: add the repository secret |
| G-21 | No project skills or agents for NATS, Centrifugo, allocation, realtime frontend, k6 | add in the plan's step 0 |
