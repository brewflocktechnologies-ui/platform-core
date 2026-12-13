# Chat design and implementation plan (PRODUCTOPS-3)

Reads with `CHAT_BASELINE.md` and `CHAT_GAP_ANALYSIS.md`.

## Module

New module `chat` (`allowedDependencies = {"allocation", "tenant"}`). All its classes are in `chat.internal`; it exposes nothing. `allocation` never depends on `chat`: chat calls `AgentAssignmentService` and listens to the assignment events.

```mermaid
flowchart LR
  C[client.html] -->|REST| T[Traefik]
  A[agent.html] -->|REST| T
  T --> P[platform-core]
  P -->|one transaction: state + outbox| DB[(PostgreSQL)]
  P -->|relay outbox| N[NATS JetStream CHAT_EVENTS]
  N -->|durable consumer chat-realtime| P
  P -->|HTTP publish| F[Centrifugo]
  F -->|WebSocket via Traefik /connection| C
  F -->|WebSocket via Traefik /connection| A
```

REST is the only command path. PostgreSQL is the only record. NATS and Centrifugo carry notifications.

## Lifecycles

| Thing | States | Transitions |
|---|---|---|
| Conversation status | `OPEN` to `RESOLVED` | created `OPEN`; assigned agent resolves. `PENDING`, `CLOSED`, reopen are not produced here |
| Assignment status | `QUEUED` to `ASSIGNED` | created `QUEUED` (an inbox without an enabled queue is refused); assignment makes it `ASSIGNED`; unassign or resolve makes it `UNASSIGNED`, and an unassigned conversation that is still open gets a new queue entry |
| Queue entry | `WAITING` to `ASSIGNED` or `CANCELLED` | `RESERVED` is never set by this service (a claim lives inside one transaction); expired `RESERVED` rows are returned to `WAITING` |
| Message | persisted once | immutable; `sequence_no` = `last_sequence + 1` under the conversation row lock |

## Allocation

A sweep (default every second) per active tenant takes waiting entries by priority, then age, skipping `MANUAL` queues and inboxes where no online agent has room. For each, in its own transaction: lock the conversation (`SKIP LOCKED`), then `AgentAssignmentService.autoAssign`: lock the inbox's online agents with free capacity (id order), pick the lowest `active_count`, break ties by the longest time since last assignment, claim capacity. Lock order everywhere: conversation, then queue entry, then agents.

## Idempotency and ordering

- A message carries `clientMessageId`. Under the conversation lock, an existing message with that id is returned unchanged.
- The outbox row is written in the same transaction as the change. The relay publishes with `Nats-Msg-Id = eventId` and marks the row only after the JetStream PubAck.
- The consumer records `(tenant, chat-realtime, eventId)` in `chat_event_consumer_checkpoint` and sends Centrifugo an `idempotency_key`.
- Delivery is at least once. Browsers order by `sequenceNo` and ignore what they already have.

## REST contract

All requests send `X-Tenant-Key`. Errors are `{"error": "..."}`: 400 invalid, 403 not allowed, 404 unknown, 409 lost race.

| Method and path | Identity | Purpose |
|---|---|---|
| `POST /chat/visitor/conversations` `{inboxId, displayName, message, clientMessageId}` | none | start; returns `conversationId`, `visitorToken` |
| `GET /chat/visitor/conversations/{id}` | `X-Visitor-Token` | status |
| `GET /chat/visitor/conversations/{id}/messages?after=&limit=` | `X-Visitor-Token` | public history |
| `POST /chat/visitor/conversations/{id}/messages` `{content, clientMessageId}` | `X-Visitor-Token` | send |
| `GET /chat/visitor/conversations/{id}/realtime-token` | `X-Visitor-Token` | Centrifugo connection token |
| `GET /chat/agent/me` | `X-Agent-Id` | availability, capacity |
| `PUT /chat/agent/status` `{availability}` | `X-Agent-Id` | go `ONLINE` or `OFFLINE` |
| `GET /chat/agent/queue` | `X-Agent-Id` | waiting conversations in my inboxes |
| `GET /chat/agent/conversations` | `X-Agent-Id` | assigned to me |
| `POST /chat/agent/conversations/{id}/claim` | `X-Agent-Id` | manual assignment |
| `GET`, `POST /chat/agent/conversations/{id}/messages` `{content, clientMessageId, visibility}` | `X-Agent-Id` | history (inbox member), send (assignee only) |
| `POST /chat/agent/conversations/{id}/resolve` | `X-Agent-Id` | resolve, release capacity |
| `GET /chat/agent/realtime-token` | `X-Agent-Id` | Centrifugo connection token |

Agent endpoints answer only when `CHAT_LOCAL_IDENTITIES=true`.

## Events

Subject `chat.events.<tenantId>.<type without the chat. prefix>`, stream `CHAT_EVENTS`, file storage.

```json
{"eventId":"uuid","eventType":"chat.message.created","eventVersion":1,"tenantId":"uuid",
 "conversationId":"uuid","occurredAt":"instant","data":{"messageId":"uuid","sequenceNo":2,"senderType":"AGENT","visibility":"PUBLIC"}}
```

Types: `chat.conversation.created|assigned|unassigned|resolved`, `chat.message.created`. Events name no agent and carry no message text: the browser fetches it over REST, so access control has one place and a lost notification is recovered by the next fetch.

## Channels and tokens

Namespace `chat`, no client-side subscribe permissions. The backend issues a 10-minute HS256 connection token whose `channels` claim subscribes server-side.

| Channel | Subscriber | Events |
|---|---|---|
| `chat:visitor.<conversationId>` | that visitor | assignment, resolve, public messages |
| `chat:agent.<agentId>` | that agent | assignment, resolve, messages of assigned conversations |
| `chat:staff.<tenantId>` | agents of the tenant | queue changes (created, assigned, unassigned, resolved), messages of unassigned conversations |

`INTERNAL` messages are never addressed to a visitor channel.

## Recovery

| Failure | Behaviour |
|---|---|
| Centrifugo down | commands succeed; consumer does not acknowledge, redelivery with delay; browsers refetch after reconnect |
| NATS down | commands succeed; outbox accumulates; relay publishes when NATS returns |
| App stops between commit and publish | the outbox row is still pending |
| Browser reconnects | new token, then `GET messages?after=<last sequence>` |

## Tasks

1. Allocation: `QUEUED` is assignable; `autoAssign`.
2. Chat module: repository SQL, conversation service, router, controller, security.
3. Outbox, NATS relay and consumer, Centrifugo publisher, tokens.
4. `LOCAL`: NATS, Centrifugo, `/connection` route.
5. Simulator pages.
6. Tests: unit, `ChatIT` (Postgres, NATS, Centrifugo containers), end-to-end script, browser run.
7. Independent review, fixes, report.
