# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

`platform-core-service`: the core API of a multi-tenant support SaaS platform. It contains two domains: a conversation-allocation engine that assigns support conversations to agents per inbox and tenant, and human-to-human chat (messages, queues, realtime) built on it; see `docs/chat/`. Spring Boot 4.1 / Java 25 / Spring Data JPA on PostgreSQL, built with Maven (no wrapper; use the system `mvn`). It is also compiled to a GraalVM native image, which constrains how code is written (see "Native image").

The service owns no infrastructure. Under `E:\AGENTICAI-SUPPORT-PLATFORM`, its neighbours own the rest:

| What | Folder | Owns |
|---|---|---|
| Database content | `DB\platform-db` | All schema (Flyway) and roles of database `platform` |
| Local stack | `INFRA\platform-infra` | Every local container: Postgres (`platform-db-local`), Traefik, NATS JetStream, Centrifugo, SonarQube, Microcks; Docker network `platform-local` |
| This service | `BE\platform-core` | The app and its container |

Repo skills in `.claude/skills/` cover the recurring work (`running-local-stack`, `mapping-entities-to-platform-db`, `adding-api-endpoint`, `fifteen-factor-review`) and how code is written here (`writing-java-25-code`, `spring-boot-practices`, `spring-modulith-modules`, `applying-solid-design`, `test-driving-changes`).

## Commands

All commands are PowerShell, run from the repo root. Quote `-D` arguments, since PowerShell otherwise splits them at the dot.

```powershell
mvn test                                              # unit tests only (Surefire)
mvn test "-Dtest=AllocationServiceTest"               # one test class
mvn test "-Dtest=AllocationServiceTest#methodName"    # one test method
mvn clean verify                                      # unit tests + AllocationIT (Failsafe; needs Docker and the platform-db checkout)
```

Run locally. The local stack must be up first (`docker compose up -d` in `INFRA\platform-infra`), and `.env` must exist (copy `.env.example`):

```powershell
mvn spring-boot:run -Plocal
```

- `-Plocal` is a Maven profile that adds the BootUI console (`/bootui`) to the classpath. Without it the app still starts (the Spring `local` profile is the default, see "Configuration") but `/bootui` is 404. JVM only; never combine it with `native`.
- BootUI itself needs no login. If the browser asks for one, it is HTTP Basic for the protected actuator endpoints: user `admin`, password `ADMIN_PASSWORD` from `.env`. Its Database and Hibernate advisors scan through the app's own datasource; a database finding (index, server or role setting) is fixed in `DB\platform-db`, not here.
- From IntelliJ any run configuration works as long as the working directory is the repo root; `.run/` holds a shared one. It does not include BootUI, which only the Maven profile adds.
- Reach the app through the gateway: `http://api.platform.localhost` (Swagger UI at `/swagger-ui/index.html`, spec at `/v3/api-docs`, health at `/actuator/health`). The process itself listens on `PORT` from `.env` (8081).
- As a container: `docker compose up --build`. The `Dockerfile` builds the GraalVM native binary, so the build takes minutes and has the native-image constraints. The container publishes no port, is reachable only through the gateway, and joins two external networks that must already exist: `platform-local` and `platform-db_platform-db-net`, both created by the local stack.

Native build (needs a GraalVM 25 JDK as `JAVA_HOME`; the default JDK on PATH is not GraalVM):

```powershell
mvn clean -Pnative native:compile -DskipTests
.\target\platform-core-service.exe
```

Other tooling:

- **Coverage + SonarQube**: `docker compose --profile tools up -d sonarqube` in `INFRA\platform-infra` (UI on `localhost:9001`), then `mvn clean verify -Pcoverage org.sonarsource.scanner.maven:sonar-maven-plugin:sonar "-Dsonar.token=<token>"`. JaCoCo only runs under `-Pcoverage`.
- **Load test (k6)**: `k6 run allocation-load.js`. Options by `-e`: `BASE_URL` (default the gateway), `TENANT_KEY` (`default-org`), `INBOX_ID`, `AGENT_IDS`, `PROFILE=smoke|load|stress`. The script expects every request to return 200, so the tenant needs an inbox with agents; the local database has no chat rows until platform-db provides a seed.
- **Manual requests (Bruno)**: open the `BRUNO` folder as a collection. Environments `Local Gateway` and `Local Direct`; ids and the tenant key are environment variables. A new or changed endpoint needs its `.bru` file updated by hand.
- **Contract test (Microcks)**: `docker compose --profile tools up -d microcks` in `INFRA\platform-infra` (UI on `localhost:8585`), then `.\microcks-import.ps1` with the app running. That script overwrites the checked-in `openapi.json` with the live spec.

## Configuration

`application.properties` contains no environment-specific value except the default profile (below). Each one is a placeholder resolved from the environment: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `ADMIN_PASSWORD` (all required, no default, startup fails without them), plus `PORT` (8080), `DB_SCHEMA` (`platform`), `ADMIN_USERNAME` (`admin`) and `HIBERNATE_STATISTICS` (`false`; `.env.example` turns it on for local tuning).

`application.properties` sets `spring.profiles.active=local`, so `local` is the default profile everywhere unless `SPRING_PROFILES_ACTIVE` overrides it. `application-local.properties` does one thing: an optional import of `.env` from the working directory. That is why the app must be started from the repo root locally, and why a deployed environment should either have no `.env` in its working directory or set another profile. Docker Compose reads the same `.env` for variable substitution, but overrides `DB_URL` (container host name `platform-db-local`) and `PORT`. A new setting needs a placeholder in `application.properties` and a line in `.env.example`. The chat settings (`NATS_URL`, `CENTRIFUGO_*`, `CHAT_LOCAL_IDENTITIES`, `CHAT_SIMULATOR_DIR`) are all optional; `CHAT_LOCAL_IDENTITIES` trusts the `X-Agent-Id` header and must stay off outside local development.

## Gateway

The app sits behind Traefik in every environment. Two routes exist for the same host name `api.platform.localhost`:

- `INFRA\platform-infra\traefik\routes\platform-core.yml`: a file-provider route to the host process at `host.docker.internal:8081`. Its port must equal `PORT` in `.env`.
- Labels on the `app` service in `docker-compose.yml`: a higher-priority route to the container, so the container wins while it is running.

`server.forward-headers-strategy=native` makes the app trust `X-Forwarded-*` from private-network proxies, which is what makes the server URL in the OpenAPI spec come out as the gateway address.

## Telemetry

Off or local unless the environment says otherwise; collected by `INFRA\platform-infra` (`docs/observability` there).

- Metrics: `/actuator/prometheus`, without a password only on `METRICS_PORT` (`TelemetryConfig`, `SecurityConfig`). Never route that port.
- Traces (in the native image the exporter is always built in, so `TRACING_EXPORT_ENABLED` only matters on the JVM): `TRACING_EXPORT_ENABLED`, `OTLP_TRACES_ENDPOINT`, `TRACING_SAMPLE_RATE`. The trace context travels in the outbox payload and a NATS header; browsers never get it.
- Logs: ECS JSON to `LOG_FILE` when set; the container logs ECS to stdout.
- Metric tags must stay bounded: no tenant, user, conversation or message ids. Never log or tag message content.

## Database

The schema belongs to `DB\platform-db`. This service never creates or alters anything: `ddl-auto=none`, no migration tool, no SQL files. A needed table, column or grant is a change in that repo.

The app connects as `platform_app` (data access only). That role carries session limits set in platform-db's `roles.sql`: `statement_timeout` 60 s (keep the JDBC `socketTimeout` above it), `lock_timeout` 10 s (a request stuck behind a row lock fails with 409 instead of waiting) and `idle_in_transaction_session_timeout` 60 s. All tables are in schema `platform`, use `uuid` ids and `timestamptz`, carry `tenant_id`, and have forced row-level security keyed on the session setting `app.tenant_id`: without it set, `platform_app` sees no rows.

The entities map four of those tables: `AgentProfile` (`chat_agent_profile`), `InboxAgent` (`chat_inbox_agent`), `ChatConversation` (`chat_conversation`, insert never happens here) and `ConversationAssignment` (`chat_conversation_assignment`), plus a read-only `Tenant`. The `chat` module reads and writes its tables (messages, contacts, visitor sessions, queues, outbox, consumer checkpoints) with `JdbcClient` in `ChatStore`, not JPA; it never changes `chat_conversation.version`, which belongs to the entity. Routing policies, attachments, receipts and conversation events are unused.

Mapping conventions:

- Entities this service never writes (`InboxAgent`, `Tenant`) are `@Immutable`.
- `ConversationAssignment` has no `version` column, so it uses versionless optimistic locking (`@OptimisticLocking(DIRTY)` + `@DynamicUpdate`) and version 7 uuids.
- The `@Modifying` updates in `AgentProfileRepository` must not get `clearAutomatically`: it would detach the conversation being assigned in the same transaction.

## Architecture

Three modules besides `config`: `allocation`, `chat` (depends on allocation; exposes nothing) and `tenant` (who the request acts for). Each top-level package is a Spring Modulith module; `ModularityTest` fails on a cycle or on use of another module's internals.

### Tenant per request

Every `/allocation/**` call must send `X-Tenant-Key` (the stable `tenant_key`, for example `default-org`, not the uuid). `HeaderTenantResolver` looks it up in `platform.tenant` and requires `status = 'ACTIVE'`: missing header is 400, unknown or inactive tenant is 403. `TenantWebConfig` hands the resolved `UUID` to controller parameters annotated `@CurrentTenant`, and the controller passes it explicitly to every service method. The header is unauthenticated, so the service is safe only behind a trusted gateway; a token-based `TenantResolver` is the planned replacement and nothing else should need to change.

Every `@Transactional` service method calls `TenantSession.apply(tenantId)` first. It runs `set_config('app.tenant_id', ..., true)`, transaction-local, which is what row-level security reads. Forgetting it fails closed (no rows, inserts rejected). Repository queries also filter on `tenant_id` explicitly; RLS is the backstop.

### Assignment flow

`AllocationController` (`/allocation/**`, all inputs are `@RequestParam`, not JSON bodies) calls two services:

- `AgentAssignmentService.assignConversation` is the single write path. In one transaction: `PESSIMISTIC_WRITE` lock on the conversation (`findForUpdate`), check it is assignable (`UNASSIGNED` and `OPEN` or `PENDING`), check the agent is a member of the conversation's inbox, then `tryAssign`. `tryAssign` claims capacity with one conditional update (`AgentProfileRepository.claimCapacity`: increments `active_count` only where availability is allowed and `active_count < max_active`), sets the conversation `ASSIGNED`, inserts the assignment row and publishes `ConversationAssignedEvent`. The unique index `uq_chat_active_assignment` is the last guard.
- `unassignConversation` (`POST /allocation/unassign`) ends the active assignment row and releases capacity. It is the only thing that lowers `active_count`; code that later resolves or closes conversations must release the same way.
- `AllocationService.bulkAssignConversations` locks up to `maxAssignments` (1 to 100) assignable conversations with `SKIP LOCKED`, highest priority then oldest, then locks the inbox's auto-assignable agents in id order (`lockAutoAssignable`; the fixed order is what stops two bulk runs deadlocking) and gives each conversation to the least-loaded candidate via `tryAssign`. The run is one transaction, so those agent rows stay locked until it commits and other assigns or status changes on them wait; that is why the cap is low. `tryAssign` returns false instead of throwing so the outer transaction is not marked for rollback.

Rules: automatic distribution (bulk, available-agents, queue view) considers only `ONLINE` agents below capacity. A manual `/assign` may also target `AWAY` or `BUSY`, never `OFFLINE`, never past capacity. Availability changes only through `/update-status`; assigning does not make an agent `BUSY`. Unknown conversation or agent within the tenant is 404, a rejected operation or a malformed or missing parameter is 400, a lost race (lock, deadlock, version or unique-index conflict) is 409. All use `ErrorResponse`.

`chat` listens to `ConversationAssignedEvent` / `ConversationUnassignedEvent` in the `BEFORE_COMMIT` phase, to close or reopen the queue entry and write the outbox row in the same transaction. A listener with effects outside the database must use the after-commit phase.

### Chat

REST is the only command path and PostgreSQL the only record. A change and its outbox row are one transaction; `RealtimePipeline` publishes the outbox to the JetStream stream `CHAT_EVENTS`, and its durable consumer pushes to Centrifugo, whose channels are granted by the connection token. Events carry ids only; browsers fetch content over REST. `Router` sweeps every tenant each second and calls `AgentAssignmentService.autoAssign`. Lock order everywhere: conversation, queue entry, agent. Delivery is at least once, and commands keep working while NATS or Centrifugo is down.

### No in-process state

Presence is the `availability` column, load is `active_count`, selection is least-loaded in SQL. There is no heartbeat, rate limiter, round-robin counter or cache, so several instances can run. An agent who disappears stays `ONLINE` until something sets them `OFFLINE`.

### Security

`SecurityConfig` defines four ordered filter chains: `/bootui/**` (dev console), Swagger/OpenAPI paths (only when `app.docs.enabled=true`), `/simulator/**` (local chat pages), and everything else. The API chain is stateless with HTTP Basic: `/allocation/**`, `/chat/**` and the health and info endpoints are `permitAll`, other actuator endpoints require the in-memory `admin` user (password from `ADMIN_PASSWORD`), and every other path is `denyAll`, so a new path prefix must be opened in `apiSecurityChain` on purpose. The API chain sends a strict `default-src 'none'` CSP and the two UI chains a relaxed same-origin one, so a new browser-rendered path needs its own matcher or it will render blank. CSRF protection is on for every chain with no exemption (`csrf.spa()`): any read sets the `XSRF-TOKEN` cookie, and every POST, PUT, PATCH or DELETE must send it back in `X-XSRF-TOKEN`, or gets 403 before the tenant check. A non-browser client may use any matching cookie and header pair. A new client has to do this; see `dev-tools/e2e/chat-e2e.mjs`. `AllowHeaderFilter` strips TRACE/TRACK from `Allow` headers.

### Native image

Reflection is not free here. `AllocationHints` registers every nested class of `AllocationController` for binding, and `PlatformServiceApplication` lists top-level response types in `@RegisterReflectionForBinding`. A new response DTO declared as a nested record in the controller is picked up automatically; one declared anywhere else must be added to that annotation, or it serializes fine on the JVM and fails in the native binary. Arrays are reflective too: `AllocationHints` registers `UUID[]`, which Hibernate creates at startup, and without it the binary crash-loops while every JVM test stays green. Unit tests cannot catch this class of failure, so after changing entities, dependencies or JSON types build the container (`docker compose build app`) and start it. `@ConditionalOnProperty` (such as `app.docs.enabled`) is evaluated when the native image is built, not when it starts. There is no Lombok or Kotlin; entities have hand-written accessors.

### OpenAPI examples are a contract

Microcks pairs a request with its expected response by example name, so every `@ExampleObject` on a parameter and on its response must share the same name (`success`, or `not-found` for `/assign` and `/unassign`, whose 200 case would change database state). Every operation also carries an `X-Tenant-Key` example under the same name. Example ids are fixed uuids declared as constants at the top of `AllocationController` (tenant `default-org`); `allocation-load.js` defaults to the same inbox id. No such rows exist locally yet. `springdoc.paths-to-match=/allocation/**,/chat/**` hides everything else from the spec; chat operations are in `openapi.json` without examples.

## Tests

Nearly all tests are plain Mockito unit tests (`@ExtendWith(MockitoExtension.class)`) that construct the class under test directly, controller included, so they do not exercise Spring MVC, security, or JPA queries. `PlatformServiceApplicationTests` is a wiring smoke test on the `test` profile (`src/test/resources/application-test.properties`: in-memory H2 with `create-drop`); H2 has no row-level security, so it proves nothing about the schema mapping.

`AllocationIT` is what proves the mapping. It runs under `mvn verify` only (Failsafe), needs Docker, and starts a Postgres 18 Testcontainer, applies platform-db's `ddl` migrations with Flyway (test scope) from `PLATFORM_DB_MIGRATIONS_DIR` (default `../../DB/platform-db/db/migrations`), then connects the app as a non-superuser `platform_app` so RLS is enforced. It is skipped, not failed, when that directory is missing. Its grants are a hand copy of platform-db's `roles.sql`; the role's session limits (timeouts) are not copied, so the test role has none. It covers the tenant header over real HTTP (200, 400, 403 and the parameter errors), tenant isolation, the missing-`set_config` case, concurrent assigns of one conversation, capacity under concurrency, least-loaded bulk assignment and unassign. `ChatIT` does the same for chat over HTTP and WebSocket, adding NATS and Centrifugo containers that it pauses to simulate outages. `dev-tools/e2e/chat-e2e.mjs` checks the running stack through the gateway (`docs/chat/README.md`).
