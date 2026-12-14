---
name: mapping-entities-to-platform-db
description: Use when adding or changing a JPA entity, repository or query in platform-core, when a table or column is missing ("relation does not exist"), when a schema change seems needed, or when a query returns no rows for the platform_app user.
---

# Mapping entities to the platform-db schema

**The database schema is owned by `E:\AGENTICAI-SUPPORT-PLATFORM\DB\platform-db` (Flyway). This service only maps onto it.** Read the DDL there (`db/migrations/ddl/versioned/V<n>.1__<table>_ddl.sql`) before writing an entity; do not guess columns.

## Rules

1. **No DDL from this repo.** `spring.jpa.hibernate.ddl-auto` stays `none`. No Flyway/Liquibase here, no loose `.sql` files, no `@Table(indexes=...)` expecting to be created.
2. **Schema is `platform`**, set once through `hibernate.default_schema`. Do not repeat `schema = "platform"` on entities.
3. **Ids are `uuid`.** Map `@Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;` (Hibernate generates the value; the column's `gen_random_uuid()` default then goes unused, which is fine). No sequences, no `allocationSize`.
4. **Every chat table has `tenant_id uuid NOT NULL`** and a composite `UNIQUE (tenant_id, id)`; foreign keys are composite `(tenant_id, <ref>_id)`. Map `tenantId` on every entity and include it in every repository query.
5. **Row-level security is forced**, keyed on the session setting `app.tenant_id`. `platform_app` sees zero rows and every insert fails until the transaction runs
   `SELECT set_config('app.tenant_id', :tenantId, true)`.
   The third argument `true` makes it transaction-local, which is what keeps it safe with a connection pool. Consequences: it must run inside the same `@Transactional` boundary as the queries, and a repository call outside a transaction never sees it.
6. **Timestamps are `timestamptz`**: map to `Instant` (or `OffsetDateTime`), never `LocalDateTime`. Hibernate's JDBC time zone is UTC.
7. **Audit columns `created_by`, `updated_by` are `NOT NULL`** on every table; `comments` is optional. Populate both on insert and update. Chat tables have `created_at` but no `updated_at`.
8. **Status columns are `text` with `CHECK` constraints.** Use `@Enumerated(EnumType.STRING)` and keep the enum constants identical to the allowed values in the DDL.
9. **Optimistic locking:** tables that have `version bigint` map it with `@Version`.

## When to stop and ask the user

- **A table, column, index or grant is missing.** That is a change in platform-db, made there with its `flyway-migration` skill from a ticket in Plane (the team's issue tracker). Do not work around it here. After the migration is applied locally, re-run `roles.sql` (see skill `running-local-stack`) so `platform_app` gets grants on new tables, then map the column.
- **Where the tenant id comes from.** No tenant context exists in `src/main` yet: no header, token claim, filter or `set_config` call. How a request identifies its tenant is an open design decision, not something to invent while mapping an entity.

## Tables for the allocation domain

| Concept | Table | Notes |
|---|---|---|
| Agent | `chat_agent_profile` | `user_id`, `availability` ONLINE/AWAY/BUSY/OFFLINE, `max_active`, `active_count`, `version`. No name, external agent id, inbox or last-activity column |
| Agent skills | `chat_agent_skill` | `agent_id`, `skill_code` |
| Agent in inbox | `chat_inbox_agent` | Agents are not tied to one inbox; membership is a row here |
| Conversation | `chat_conversation` | `status` OPEN/PENDING/RESOLVED/CLOSED is separate from `assignment_status` UNASSIGNED/QUEUED/ASSIGNED; `assigned_agent_id`, `last_activity_at` |
| Assignment history | `chat_conversation_assignment` | `assigned_at`, `ended_at`, `reason` |
| Queue | `chat_queue`, `chat_queue_entry` | |
| Attempts, outbox | `chat_assignment_attempt`, `chat_outbox_event` | |

## What is mapped today

`AgentProfile`, `InboxAgent`, `ChatConversation`, `ConversationAssignment` and a read-only `Tenant`. Use them as the pattern for a new entity: uuid id, `tenantId`, `Instant`, enums matching the `CHECK` values, `created_by` / `updated_by` set to `AgentAssignmentService.ACTOR`.

Every transactional service method starts with `TenantSession.apply(tenantId)`, and every repository query filters on `tenant_id`. A query that returns nothing for rows you can see as `postgres` almost always means `apply` was not called in that transaction.

Add a case to `AllocationIT` for any new entity or query: it is the only test that runs on the real schema with row-level security.

## Checking a mapping

- Run once with the environment variable `SPRING_JPA_HIBERNATE_DDL_AUTO=validate` (not a committed change): startup fails on any table or column mismatch.
- Inspect the real table: `docker exec platform-db-local psql -U postgres -d platform -c "\d platform.chat_conversation"`.
- The H2 context test cannot prove a Postgres mapping (no RLS, no `timestamptz`, no `CHECK`). Say so when reporting.
