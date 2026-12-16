# Phase 10 baseline (PRODUCTOPS-39)

What exists before Phase 10 work starts. Read on `dev` on 2026-12-16 by code inspection; no tests or builds were run
for this document, so "exists" does not mean "verified passing". The chat V1 gate (`docs/chat/DEFINITION_OF_DONE.md`,
2026-12-15) is the last executed evidence.

Most of the ticket's mission was delivered by PRODUCTOPS-17 (`chat` module). Phase 10 is completion and hardening,
not a new build.

## Repositories

| Repository | Branch read | Role |
|---|---|---|
| platform-core | `dev` | `chat` Modulith module: REST, workers, outbox, NATS, Centrifugo |
| platform-db | `dev` | `platform.chat_*` tables. Next free migrations: DDL `V44.1`, DML `V13.1` |
| platform-infra | `dev` | NATS JetStream, Centrifugo, Traefik, local and stage compose |
| platform-agentweb | `dev` | Inbox, offers, supervisor screens, through platform-bff |
| platform-widget | `story/chat-receipts-typing-alerts` (merged; base new work on `main`) | Customer widget |

## Existing

| Area | What | Where |
|---|---|---|
| Entities | workforce `chat_agent`, `chat_agent_inbox`; `chat_agent_session`; `chat_queue_entry`; `chat_assignment` (one row per offer); `chat_outbox`; `chat_pending_work`; forced RLS, partial unique and due indexes | platform-db `V30` to `V43` |
| Message APIs | staff and widget filter chains, idempotent send, sequences, keyset history (`beforeSeq`), read and delivered cursors, typing | `docs/chat/API.md` |
| Queue and allocation | FIFO per inbox, least loaded then longest idle, offers with expiry, accept, decline, manual claim, transfer, close, presence sweeper | `chat/internal/assignment` |
| Availability and presence | agent status, 45 s session leases, capacity `max_concurrent` | `chat/internal/workforce` |
| Outbox | 50-row batches, 30 s lease, `SKIP LOCKED`, backoff to 60 s, `DEAD` at 30 attempts, metric `chat.outbox.dead` | `chat/internal/events/OutboxRelay.java` |
| NATS | stream `CHAT_EVENTS_V1` on `chat.v1.>` (created by platform-core; 7 days, 512 MiB, 2 min duplicate window); durable `chat-realtime`, explicit ack, 30 s ack wait, 10 deliveries | `NatsGateway.java` |
| Centrifugo | one `chat` namespace, channels fixed in the signed token, batch publish with idempotency key; only `/connection` is routed by the gateway | `chat/internal/realtime`, infra `centrifugo/config.json`, `compose.yaml` |
| Authorization | entitlement `HUMAN_CHAT`, flag `capability.human-chat`, permissions `chat.configure`, `chat.agent`, `chat.supervise`, workspace checks in `ChatScope` | platform-core |
| Dashboard | availability, offers with countdown, accept, decline, claim, transfer, live thread, polling fallback, supervisor list | agentweb `features/inbox`, `chatwork`, `chatsupervise` |
| Widget | live messages, token refresh, reconnect, gap recovery, polling fallback | `panel/live.ts`, `chat/bridge.ts` |
| Tests | `Chat*IT` (race, RLS, isolation, events, outbox, realtime, without servers), `ModularityTest`, Bruno `Chat` 01 to 86, load script `tests/chat-load/chat-load.mjs` (50 visitors, 10 agents, capacity 3, 60 sockets) | core, infra |
| Skills and agents | core: 12 skills, `identity-security-reviewer` agent; agentweb: 10 skills; db: `flyway-migration`; infra and widget: none | `.claude` |

Valkey is not used by chat: presence and queues are in PostgreSQL. That satisfies "Valkey only for non-authoritative
state", and Phase 10 adds no Valkey use.
