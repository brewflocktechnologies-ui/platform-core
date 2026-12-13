# Chat gap analysis (PRODUCTOPS-3, Stage 0)

What the ticket asks for, against what exists (`CHAT_BASELINE.md`).

| Capability | Exists | Gap | Where it is closed |
|---|---|---|---|
| Chat module in the modulith | no | New module `chat` | platform-core |
| Conversation creation | no (rows are never inserted) | Create contact, visitor session, conversation, queue entry in one transaction | `chat` |
| Message persistence, ordering, idempotency, history | tables and unique indexes only | Service and REST endpoints | `chat` |
| Conversation status changes (resolve) | no | Resolve releases capacity and cancels a waiting queue entry | `chat` calling `allocation` |
| Transactional outbox | table only | Write in the business transaction; relay to NATS | `chat` |
| Agent availability and capacity | yes (`allocation`) | Going ONLINE must trigger routing | `chat` routing trigger |
| Inbox eligibility | yes | none | |
| Persistent queue entries | table only | Enqueue on creation; claim with `SKIP LOCKED` | `chat` |
| Least-active routing | bulk assign only, for `UNASSIGNED` conversations | Per-conversation automatic assignment of `QUEUED` conversations | `allocation` (one new method) |
| Round-robin tie-break | no (removed with the in-process counter) | Among equally loaded agents, the one assigned longest ago | `allocation`, from assignment history |
| Manual assignment | yes | Must also accept a `QUEUED` conversation and close its queue entry | `allocation` + `chat` listener |
| Assignment history | yes | none | |
| Capacity release | yes (unassign) | Resolve must release | `chat` calling `allocation` |
| Recovery of abandoned reservations | no | Expired `RESERVED` entries return to `WAITING` | `chat` routing sweep |
| NATS JetStream, `CHAT_EVENTS`, durable consumer | no | Container, stream, consumer | `LOCAL` + `chat` |
| Centrifugo, private channels, tokens | no | Container, namespace, publication adapter, token endpoint | `LOCAL` + `chat` |
| Traefik WebSocket route | no | Route `/connection` to Centrifugo | `LOCAL` |
| `client.html`, `agent.html` | no | Two static pages on the gateway origin | platform-core `dev-tools/chat-simulator`, served by `LOCAL` |
| Local identities without real authentication | tenant header only | Visitor session token (hashed in `chat_visitor_session`); agent header behind a switch that is off by default | `chat` |
| Tests | allocation only | Unit, modularity, Postgres, NATS, Centrifugo, tenant isolation, idempotency, routing concurrency, browser | platform-core |

## Schema changes needed in platform-db

**None.** Every table, constraint and index the design needs is already there. Two things the database does not have are data, not schema:

1. **Demo data** (one channel, inbox, queue and two agents per demo tenant). No service may seed, so this is a local seed script for platform-db to own. Until it exists there, the local demonstration creates the rows with a clearly named local-only SQL file kept in this repository's `local/` folder and run by hand as the database admin. It is not a migration and is never applied by the application.
2. **A `platform-infra` repository.** It does not exist. NATS and Centrifugo are added to `LOCAL`, the existing shared infrastructure stack.

## Deliberate limits of this prototype

| Topic | In this prototype | Needed before production |
|---|---|---|
| Agent identity | `X-Agent-Id` header, accepted only when `CHAT_LOCAL_IDENTITIES=true` (default `false`) | Token-based identity and authorisation (Keycloak, OpenFGA per PRODUCTOPS-4) |
| Visitor identity | Opaque token issued at conversation start, stored as a SHA-256 hash, 24 h lifetime | Origin checks, rotation, rate limiting |
| Tenant | `X-Tenant-Key` header, unauthenticated, as today | Derived from the caller's token |
| Centrifugo | One node, memory engine | Redis engine when more than one node |
| Transfer, reopen, typing, presence, attachments, receipts | Not implemented | Later tickets |
| Load (100 RPS gate in PRODUCTOPS-4) | Not run | After functional gates |
| Native image | Not built with the new NATS dependency | Build and run the native binary |
