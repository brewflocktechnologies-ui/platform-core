# Allocation remap onto the platform schema: design

Date: 2026-12-12. Status: implemented, except local demo data (call 6), which needs a seed in platform-db.

## Intent

`platform-core` cannot serve a single allocation request today. Its JPA entities describe legacy tables (`agents`, `conversations`, `agent_assignments`, numeric ids) that do not exist in the platform database, so every `/allocation/*` call fails. This work makes the allocation API run against the real `platform.chat_*` tables, isolated per tenant, and removes the in-memory state that limits the service to one instance.

## Goals

1. Every `/allocation/*` endpoint works against the local platform database, connected as `platform_app`, with row-level security enforced.
2. A request acts on exactly one tenant and can never read or write another tenant's rows.
3. Agent load follows the schema's capacity model (`max_active`, `active_count`), not the legacy rate limit.
4. No request state held in process memory. Two instances of the service behave correctly.
5. The mapping is proven against real Postgres, not H2.

## Non-goals (later phases)

- Queues: `chat_queue`, `chat_queue_entry`, `chat_routing_policy`, `chat_assignment_attempt`. Conversations with `assignment_status = 'QUEUED'` are ignored by this phase.
- The outbox (`chat_outbox_event`) and `chat_conversation_event`.
- Keycloak or any token-based authentication.
- Conversation lifecycle (create, resolve, close), messages, contacts.
- Redesigning the API style (inputs stay `@RequestParam`).
- Any change to the platform-db repository.

## Anti-goals

- Creating, altering or seeding tables from this repository.
- Exposing the API publicly while the tenant comes from an unauthenticated header.
- Keeping any legacy entity, table name or numeric id "for compatibility". There are no consumers to protect.

## Constraints

- Schema is fixed by `DB/platform-db` (26 tables, schema `platform`). Chat tables: `uuid` ids, `tenant_id NOT NULL`, composite `UNIQUE (tenant_id, id)`, composite foreign keys, forced row-level security on `app.tenant_id`, `timestamptz`, `created_by` and `updated_by` both `NOT NULL`, no `updated_at`.
- `platform.tenant` and `platform.platform_user` have no row-level security; `platform_app` can read them.
- `uq_chat_active_assignment` guarantees at most one assignment with `ended_at IS NULL` per conversation.
- `uq_chat_agent_user` guarantees one agent profile per `(tenant_id, user_id)`.
- The service is built as a GraalVM native image; reflection needs registration.
- Tenant ids are generated per database, so they differ between environments. `tenant_key` is stable.

## Approaches considered

**How far to follow the schema's model**

| Option | Trade-off |
|---|---|
| Faithful port: keep rate limit and in-memory round-robin, change only ids, tables and tenant | Smallest change; keeps logic the schema was not designed for and the single-instance limit |
| **Core tables, schema rules (chosen)** | Maps four tables, adopts capacity and least-loaded selection in SQL, removes all in-memory state; queues and outbox wait |
| Full schema model | Complete, but roughly three times the work and needs product decisions on queue behaviour |

Chosen by the user: the middle option gives a correct, stateless service now without committing to queue semantics that are not yet specified.

**Where the tenant comes from**

| Option | Trade-off |
|---|---|
| **Request header behind one interface (chosen)** | Works today with no identity provider; unsafe to expose publicly until replaced |
| Keycloak token claim now | Secure immediately; blocked on running Keycloak locally and agreeing realm and claim names |
| Tenant in the URL path | Easy to see and test; changes every route and still needs a token check later |

Chosen by the user: header now, token later, with the swap confined to one class.

**Agent presence**

| Option | Trade-off |
|---|---|
| **Availability column only (chosen)** | Stateless; an agent who disappears stays `ONLINE` until something sets them `OFFLINE` |
| Keep the in-memory 20-second heartbeat | Catches silent disconnects; single instance only |
| New `last_seen_at` column | Stateless and catches disconnects; blocked on a platform-db migration |

Chosen by the user: availability only. The heartbeat endpoint and tracker are removed.

## Design

### Tenant handling

*Decided by the user: header now, validated against `platform.tenant`, behind an interface.*

- **`TenantResolver`** (interface): given the HTTP request, returns the tenant's `UUID` or throws. One implementation, `HeaderTenantResolver`.
- **Header: `X-Tenant-Key`**, carrying `tenant_key` (for example `default-org`), not the uuid. *My call:* the key is stable across environments, so examples, the load test and contract tests are portable; the column's own comment says it exists for API access and routing. The resolver looks the key up in `platform.tenant` and requires `status = 'ACTIVE'`. That lookup is the validation. No caching (it would be per-process state); it is one indexed read.
- **Scope:** applies to `/allocation/**` only. Actuator and docs paths are unaffected.
- **Errors:** header missing or blank gives 400; unknown or non-active tenant gives 403. Both use the existing `ErrorResponse` shape.
- **Passing the tenant down:** the controller receives the resolved `UUID` as a method argument (a `HandlerMethodArgumentResolver`) and passes it explicitly to every service method. *My call:* explicit parameters fit the existing Mockito test style and avoid hidden thread-bound state under virtual threads.
- **Row-level security:** a small component, `TenantSession`, runs `SELECT set_config('app.tenant_id', :tenantId, true)`. Every `@Transactional` service method calls it first. It is transaction-local, so it is safe with the connection pool. Forgetting the call fails closed: no rows are visible and inserts are rejected.
- **Defence in depth:** every repository query also filters on `tenant_id` explicitly. Row-level security is the backstop, not the only check.
- **Later swap:** a `JwtTenantResolver` replaces the header implementation. Nothing else changes.

### Entities

Four entities replace `Agent`, `Conversation` and `AgentAssignment`. Rules from the repo skill `mapping-entities-to-platform-db` apply (uuid ids, `Instant`, `tenantId` on each, enums matching the `CHECK` values, `@Version` where the table has `version`).

| Entity | Table | Mapped columns beyond id, tenant, audit |
|---|---|---|
| `AgentProfile` | `chat_agent_profile` | `userId`, `maxActive`, `activeCount`, `availability` (ONLINE, AWAY, BUSY, OFFLINE), `version` |
| `InboxAgent` | `chat_inbox_agent` | `inboxId`, `agentId` |
| `ChatConversation` | `chat_conversation` | `inboxId`, `status` (OPEN, PENDING, RESOLVED, CLOSED), `assignmentStatus` (UNASSIGNED, QUEUED, ASSIGNED), `assignedAgentId`, `priority`, `lastActivityAt`, `version`. Other `NOT NULL` columns (`workspace_id`, `channel_id`, `contact_id`, `last_sequence`) are mapped read-only; this service never inserts conversations |
| `ConversationAssignment` | `chat_conversation_assignment` | `conversationId`, `agentId`, `assignedBy`, `assignedAt`, `endedAt`, `reason` |

Audit columns: `created_by` and `updated_by` are set to the constant `platform-core` until user identity exists. `assignedBy` stays null for the same reason. *My call.*

### Rules

*Decided by the user: capacity replaces the rate limit; availability alone decides presence.*

- **Auto-assignable agent** (bulk assign, available-agents, queue view): member of the inbox, `availability = 'ONLINE'`, `active_count < max_active`.
- **Manually assignable agent** (`/assign`): member of the conversation's inbox, `availability <> 'OFFLINE'`, `active_count < max_active`. *My call:* a supervisor may assign to an AWAY or BUSY agent, but never past capacity.
- **Assignable conversation:** `assignment_status = 'UNASSIGNED'` and `status IN ('OPEN','PENDING')`.
- **Availability is set only by `/update-status`.** Assigning no longer flips an agent to BUSY; capacity does that job. *My call.*
- **Selection strategy:** least loaded first (`active_count` ascending, then `id` for a stable order). This matches the schema's default queue strategy `LEAST_ACTIVE`.

### Operations

All run in one transaction, after `TenantSession`.

**Assign one conversation to a named agent**
1. Lock the conversation row (`PESSIMISTIC_WRITE`). Reject if it is not assignable.
2. Check the agent is a member of the conversation's inbox.
3. Claim capacity with one conditional update: increment `active_count` (and `version`) where the agent is not OFFLINE and `active_count < max_active`. Zero rows updated means reject. This is the concurrency guard for agent load; it needs no application lock.
4. Set `assigned_agent_id` and `assignment_status = 'ASSIGNED'` on the conversation.
5. Insert the assignment row. The unique index is the final backstop against a double assignment.

**Bulk assign for an inbox**
1. Select up to `maxAssignments` assignable conversations, highest `priority` first, then oldest, with `FOR UPDATE SKIP LOCKED` so two concurrent bulk runs do not collide.
2. For each, pick the least-loaded auto-assignable agent with `FOR UPDATE SKIP LOCKED`, then perform steps 3 to 5 above.
3. Stop early when no agent has capacity. Report assigned and total counts as today.

**Unassign** (new endpoint, `POST /allocation/unassign`). *My call:* without it, `active_count` only ever rises and agents fill up permanently.
1. Lock the conversation; reject if it has no active assignment.
2. Set `ended_at` on the active assignment row, with a `reason`.
3. Clear `assigned_agent_id`, set `assignment_status = 'UNASSIGNED'`.
4. Decrement the agent's `active_count`, never below zero.

Whoever later implements resolving or closing a conversation must perform the same release. That code does not exist yet and is out of scope; the release logic is a reusable service method for it.

### API

Base path stays `/allocation`. All ids are uuids. Every call requires `X-Tenant-Key`.

| Endpoint | Change |
|---|---|
| `POST /assign?conversationId&agentId` | `inboxId` parameter removed (taken from the conversation) |
| `POST /bulk-assign?inboxId&maxAssignments` | ids become uuid |
| `GET /available-agents?inboxId` | returns agent views, not entities |
| `POST /update-status?agentId&status` | `inboxId` removed; `status` accepts ONLINE, AWAY, BUSY, OFFLINE |
| `GET /queue?inboxId` | returns agent and conversation views |
| `POST /unassign?conversationId` | new |
| `POST /heartbeat` | removed |

Responses stop exposing entities. Views are nested records in the controller, so the native-image hints pick them up: an agent view (`id`, `userId`, `availability`, `activeCount`, `maxActive`) and a conversation view (`id`, `inboxId`, `status`, `assignmentStatus`, `assignedAgentId`, `priority`, `createdAt`). Timestamps are `Instant`, serialized with an offset, so the OpenAPI customizer that rewrites `date-time` formats is deleted.

Errors keep the `ErrorResponse` shape: 400 for a rejected operation, 404 for an unknown agent or conversation within the tenant, plus the two tenant errors above. The 404 is a change for `/assign`, which today answers 400 for an unknown conversation or agent. Its Microcks example pair (`rejected`, currently a 400 for conversation `999999999`) moves to the 404 response with a random uuid, which keeps it independent of database state.

### Removed

`Agent`, `Conversation`, `AgentAssignment` and their repositories; `RateLimiter`; `RoundRobinSelector`; `InboxRoundRobinService`; `OnlineStatusTracker`; `AgentStatus`; `ConversationStatus`; the heartbeat endpoint; the `localDateTimeAsPlainString` customizer; their tests. `spring.cache.type=simple` and the cache starter go too if nothing else uses them.

The two Spring events (`ConversationAssignedEvent`, `ConversationUnassignedEvent`) stay and gain `tenantId`; they are the hook the outbox phase will attach to.

### Testing

- **Unit tests:** Mockito, existing style, for services and controller.
- **Integration tests (new, `*IT`, run by `mvn verify`):** Testcontainers Postgres 18. The schema comes from platform-db's own migration files, read from a directory given by the environment variable `PLATFORM_DB_MIGRATIONS_DIR` (default `../../DB/platform-db/db/migrations`), applied with Flyway as a test-scoped dependency. Flyway is pointed at the `ddl` subfolder only: platform-db keeps DDL and DML as two streams whose version numbers overlap, so scanning both at once fails, and the tests create their own data anyway. Test setup then creates a non-superuser role and restates the grants `platform_app` gets from platform-db's `roles.sql` (that script is psql-only and cannot run over JDBC, so the copy is commented as such), and the application under test connects as that role so row-level security is real. The tests insert their own tenants, inbox, agents and conversations. If the migrations directory is absent, the integration tests are skipped with a clear message rather than failing. *My call*; see "Calls to confirm".
- **Must be covered by integration tests:** tenant A cannot see or assign tenant B's rows; a missing `set_config` yields no rows; two concurrent assigns of one conversation produce exactly one assignment; an agent at capacity is never exceeded under concurrent assigns; bulk assign distributes to the least loaded; unassign frees capacity.
- **Context test:** stays on H2 as a wiring smoke test only.

### Local data, examples and tooling

The local database has four tenants and no chat rows. This repository must not seed data. The build includes a documented, repeatable way to create local demo data through means that respect that rule; the mechanism is one of the calls to confirm below.

OpenAPI examples, `openapi.json`, `allocation-load.js` and the Microcks pairing are updated to uuids and the tenant header. Example ids must match whatever the demo data defines.

`CLAUDE.md`, `README.md` and the repo skills are updated to describe the new model.

## Calls to confirm

These are my proposals, not decisions you made. Each changes what gets built.

1. **Header name and content:** `X-Tenant-Key` carrying `tenant_key`, rather than `X-Tenant-Id` carrying the uuid.
2. **Manual assign may target AWAY or BUSY agents** (never OFFLINE, never past capacity).
3. **Assigning does not change an agent's availability.**
4. **An unassign endpoint is added** in this phase.
5. **Integration tests read platform-db's migration files from a sibling directory**, and are skipped when it is absent. The alternative is to wait for a published migrator image.
6. **Local demo data:** a small DML seed (one inbox, a channel, a contact, three agents, a few conversations for `default-org`) is requested in platform-db through its normal ticket flow, with fixed uuids so examples are stable. Until it lands, the load and contract tests cannot run; integration tests are unaffected because they create their own data.
7. **Audit columns hold the constant `platform-core`** until user identity exists.

## Risks

- **`active_count` drift.** Nothing closes conversations yet, so counts are only released by unassign. Once lifecycle code exists it must release too. A reconciliation query (count active assignments per agent) is cheap and can be added if drift appears.
- **Header trust.** Anyone who can reach the service can claim any tenant. Acceptable only while the service is reachable solely through the local gateway. The token phase must land before any shared environment.
- **Stale ONLINE agents.** An agent who closes the browser keeps receiving conversations until set OFFLINE. Accepted for this phase; the `last_seen_at` option remains open.
- **Grants on new tables.** Local migrations run as `postgres`, so `platform_app` loses access to tables added later until `roles.sql` is re-run. Not caused by this work, but it will surface during it.

## Left to the builder

Class and package names, repository method shapes, whether the conditional updates are JPQL or native, how the argument resolver is registered, the exact wording of error messages, and how tests are grouped.
