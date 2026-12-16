---
name: chat-realtime-events
description: Use when changing chat's outbox, NATS JetStream stream or consumer, Centrifugo publishing, channels or connection tokens, or when live updates do not arrive.
---

# Chat events and realtime

`PostgreSQL -> chat_outbox -> OutboxRelay -> JetStream CHAT_EVENTS_V1 -> RealtimeConsumer -> Centrifugo -> browser`,
all under `chat/internal` (`events/`, `realtime/`).

## Rules

- A state change and its event are one transaction (`Outbox.add`, then `Outbox.due` last). No NATS or HTTP call inside it.
- Events and pushes carry ids only, never text. A push means "fetch": REST is the truth.
- Delivery is at least once. A new consumer or client must be harmless on a repeat; there is no receipts table.
- Channels come only from the signed token (`RealtimeTokens`); clients never subscribe. A new channel kind needs a test
  that the wrong caller does not get it.
- `RealtimeRouting.route` decides who is told. Inbox channels carry `queue.changed` only.
- Retries: nak delay up to 30 s, `NatsGateway.MAX_DELIVERIES` deliveries, then dropped and counted in
  `chat.realtime.dropped{reason}`. The outbox gives up after 30 attempts (`DEAD`, `chat.outbox.dead`).
- Stream and consumer are declared by the application; change limits in `NatsGateway`, they update on start.

## Verify

```powershell
mvn test "-Dtest=RealtimeConsumerTest,RealtimeRoutingTest"
mvn verify "-Dit.test=ChatRealtimeIT,ChatOutboxIT"          # real NATS and Centrifugo containers
node dev-tools/verification/chat-recovery.mjs               # outages, against the running platform
```

Replay of `DEAD` rows: the SQL under "Chat" in `CLAUDE.md`. Operations: `docs/chat/RUNBOOK.md`.
