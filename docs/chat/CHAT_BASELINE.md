# Chat baseline (PRODUCTOPS-3, Stage 0)

What exists before any chat code is written. Every statement here was read from the repositories or the local database on 2026-12-13; nothing is assumed.

## Repositories

| Ticket name | Found | Notes |
|---|---|---|
| platform-core | `BE\platform-core`, branch `story/PRODUCTOPS-3` off `main` (`58fffbd`) | Spring Boot application, see below |
| platform-db | `DB\platform-db` | Flyway migrations. Has uncommitted work in progress by someone else on `V27.1` and `roles.sql`; not touched |
| platform-infra | **does not exist** | The shared local infrastructure is `LOCAL` (Traefik only). It is not a git repository |

## platform-core

| Item | Value |
|---|---|
| Build | Maven, no wrapper |
| Java | 25 |
| Spring Boot | 4.1.2 |
| Spring Modulith | 2.1.1 (`starter-core`, `starter-test`); no JPA event registry |
| Web | Spring MVC on virtual threads |
| Persistence | Spring Data JPA, `ddl-auto=none`, role `platform_app` |
| Packaging | JVM jar and GraalVM native image |
| Root package | `com.brewflock.platformservice` (`PlatformServiceApplication`) |

Modules (verified by `ModularityTest`): `allocation`, `tenant`, `config`. `allocation -> tenant` is the only dependency.

Existing behaviour that chat builds on:

- **Tenant per request.** `X-Tenant-Key` header, resolved to a tenant id; every transactional method calls `TenantSession.apply`, which sets `app.tenant_id` for the transaction.
- **Assignment.** `AgentAssignmentService.assignConversation` / `tryAssign` / `unassignConversation`: conversation row lock, conditional capacity claim, assignment history row, `ConversationAssignedEvent` / `ConversationUnassignedEvent` published in the transaction.
- **Availability.** `/allocation/update-status` sets `chat_agent_profile.availability`.
- **Entities mapped:** `chat_agent_profile`, `chat_inbox_agent`, `chat_conversation` (assignment columns only, never inserted), `chat_conversation_assignment`, `tenant`.
- **Not present:** messages, conversation creation, queues, outbox, NATS, Centrifugo, any browser page, any scheduled job.

Tests: 71 unit tests (Mockito, `ModularityTest`), 7 integration tests in `AllocationIT` (Postgres 18 Testcontainer, platform-db migrations, non-superuser role).

## Database (schema `platform`)

All 20 chat tables already exist with forced row-level security on `tenant_id = app.tenant_id`. `tenant` and the other foundation tables have no row-level security. The tables this work uses:

| Table | Relevant columns and constraints |
|---|---|
| `chat_channel` | `workspace_id`, `kind`, `allowed_origins`, `enabled` |
| `chat_inbox` | `workspace_id`, `channel_id` (nullable), `enabled` |
| `chat_queue` | `inbox_id`, `strategy` in `MANUAL`, `ROUND_ROBIN`, `LEAST_ACTIVE`, `enabled` |
| `chat_queue_entry` | `state` in `WAITING`, `RESERVED`, `ASSIGNED`, `CANCELLED`; `priority`, `attempt_count`, `reserved_until`, `enqueued_at`; unique active entry per conversation (`uq_chat_active_queue_entry`); claim index `ix_chat_queue_claim` |
| `chat_contact`, `chat_visitor_session` | visitor identity; `token_hash`, `expires_at`, `revoked_at` |
| `chat_conversation` | `status` in `OPEN`, `PENDING`, `RESOLVED`, `CLOSED`; `assignment_status` in `UNASSIGNED`, `QUEUED`, `ASSIGNED`; `last_sequence`, `last_activity_at`, `version`; `workspace_id`, `channel_id`, `inbox_id`, `contact_id` all required |
| `chat_message` | `sequence_no > 0`, unique per conversation (`uq_chat_message_sequence`); `client_message_id` unique per conversation when set (`uq_chat_message_idempotency`); `sender_type` in `CUSTOMER`, `AGENT`, `SYSTEM`; `visibility` in `PUBLIC`, `INTERNAL` |
| `chat_conversation_assignment` | one open row per conversation (`uq_chat_active_assignment`) |
| `chat_assignment_attempt` | `outcome`, `reason` per routing attempt |
| `chat_outbox_event` | `event_type`, `aggregate_id`, `payload jsonb`, `published_at`, `attempts`, `next_attempt_at`; pending index `ix_chat_outbox_pending` |
| `chat_event_consumer_checkpoint` | unique `(tenant_id, consumer_name, event_id)` |

Every table also has `created_at`, `updated_at`, `created_by`, `updated_by`, `comments`.

**State of the local database when inspected:** the container had been recreated. DDL was at `26.3`, the `tenant` table was empty, and the roles `platform_app` and `platform_migrator` did not exist. That is a prerequisite for the local demonstration, not for the automated tests, which build their own database.

## Local infrastructure

| Service | Where | State |
|---|---|---|
| PostgreSQL 18 | `DB\platform-db\compose.yaml`, container `platform-db-local`, `127.0.0.1:5432` | running |
| Traefik v3.8 | `LOCAL\compose.yaml`, container `platform-traefik`, port 80, network `platform-local` | running |
| Route to platform-core | `deploy/local/traefik/platform-core.yml`: `api.platform.localhost` to host port 8081 | present |
| NATS JetStream | none | **missing** |
| Centrifugo | none | **missing** |
| Redis | none | not needed for one Centrifugo node |

Images `nats:2-alpine` and `centrifugo/centrifugo:v6` are already present locally.

## Work items read

- PRODUCTOPS-3 (this epic), PRODUCTOPS-4 (implementation sequence, acceptance gates, event sample), PRODUCTOPS-6 (NATS and Centrifugo compose and config reference). PRODUCTOPS-2 is empty.
