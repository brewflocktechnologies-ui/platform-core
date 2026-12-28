# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

`platform-core-service`: the core API of a multi-tenant support SaaS platform. Spring Boot 4.1 / Java 25 / Spring Data JPA on PostgreSQL, built with Maven (no wrapper; use the system `mvn`). It is also compiled to a GraalVM native image, which constrains how code is written (see "Native image").

Today its modules are `config` (security, OpenAPI, telemetry, `Allow`-header filter), `identity` (Keycloak access tokens, the global platform user), `tenancy` (tenant registry, memberships, `X-Tenant-ID` selection), `organization` (organizations, workspaces and their memberships), `entitlement` (subscription, plan and overrides), `feature` (rollout flags, effective access, support mode) and `problem` (domain refusals as RFC 9457). `authorization` (`AuthorizationService`, `Permissions`) is the one place that evaluates memberships and role permissions. `chat` is human support chat (setup, the website widget, conversations, messages, agents, queue and assignment, events and realtime delivery; see "Chat").

The service owns no infrastructure. Under `E:\AGENTICAI-SUPPORT-PLATFORM`, its neighbours own the rest:

| What | Folder | Owns |
|---|---|---|
| Database content | `DB\platform-db` | All schema (Flyway) and roles of database `platform` |
| Local stack | `INFRA\platform-infra` | Every local container (Postgres `platform-db-local`, Traefik, SonarQube, Microcks and the other shared services); Docker network `platform-local` |
| This service | `BE\platform-core` | The app and its container |

Skills live in the central `platform-skills` plugin ([brewflocktechnologies-ui/platform-skills](https://github.com/brewflocktechnologies-ui/platform-skills)), not in this repository. Load it with `claude --plugin-dir <your clone>`, or set `CLAUDE_CODE_PLUGIN_DIRS` to the clone. Invoke a skill as `platform-skills:<name>`. Its skills for this repository cover the recurring work (`feature-flags-and-entitlements`, `tenant-context-and-rls`, `keycloak-jwt-security`, `running-local-stack`, `mapping-entities-to-platform-db`, `adding-api-endpoint`, `fifteen-factor-review`) and how code is written here (`writing-java-25-code`, `spring-boot-practices`, `spring-modulith-modules`, `applying-solid-design`, `test-driving-changes`).

## Branches and pull requests

Always create the story branch `story/<KEY>` from the latest `origin/dev`, and open its pull request against `dev` (`gh pr create --base dev`; GitHub's default is still `main`). Never branch from or open a pull request against `main`; moving `dev` into `main` is a separate step, done only when asked.

## Commands

All commands are PowerShell, run from the repo root. Quote `-D` arguments, since PowerShell otherwise splits them at the dot.

```powershell
mvn test                                              # unit tests only (Surefire)
mvn test "-Dtest=SecurityConfigTest"                  # one test class
mvn test "-Dtest=SecurityConfigTest#methodName"       # one test method
mvn clean verify                                      # unit tests + *IT tests (Failsafe; needs Docker and platform-db)
```

Run locally. The local stack must be up first (`docker compose up -d` in `INFRA\platform-infra`), and `.env` must exist (copy `.env.example`):

```powershell
mvn spring-boot:run -Plocal
```

- `-Plocal` is a Maven profile that adds the BootUI console (`/bootui`) to the classpath. Without it the app still starts (the Spring `local` profile is the default, see "Configuration") but `/bootui` is 404. JVM only; never combine it with `native`.
- BootUI itself needs no login. If the browser asks for one, it is HTTP Basic for the protected actuator endpoints: user `admin`, password `ADMIN_PASSWORD` from `.env`. Its Database and Hibernate advisors scan through the app's own datasource; a database finding (index, server or role setting) is fixed in `DB\platform-db`, not here.
- From IntelliJ any run configuration works as long as the working directory is the repo root; `.run/` holds a shared one. It does not include BootUI, which only the Maven profile adds.
- Reach the app through the gateway: `http://api.platform.localhost` (Swagger UI at `/swagger-ui/index.html`, spec at `/v3/api-docs`, health at `/actuator/health`). The process itself listens on `PORT` from `.env` (8081).
- As a container: `docker compose up --build`. The `Dockerfile` builds the GraalVM native binary, so the build takes minutes and has the native-image constraints. The container publishes no port, is reachable only through the gateway, and joins three external networks that must already exist: `platform-local`, `platform-db_platform-db-net` and `platform-observability` (the last only when the stack includes its observability file).

Native build (needs a GraalVM 25 JDK as `JAVA_HOME`; the default JDK on PATH is not GraalVM):

```powershell
mvn clean -Pnative native:compile -DskipTests
.\target\platform-core-service.exe
```

Other tooling:

- **Coverage + SonarQube**: `docker compose --profile tools up -d sonarqube` in `INFRA\platform-infra` (UI on `localhost:9001`), then `mvn clean verify -Pcoverage org.sonarsource.scanner.maven:sonar-maven-plugin:sonar "-Dsonar.token=<token>"`. JaCoCo only runs under `-Pcoverage`.
- **Manual requests (Bruno)**: open the `BRUNO` folder as a collection. Environments `Local Gateway` and `Local Direct`. A new or changed endpoint needs its `.bru` file updated by hand.
- **Running-platform checks** (`dev-tools/verification/`, stack and app up): `node dev-tools/verification/probe.mjs <report.json>` sends every operation requests it must refuse; `contract-check.mjs` compares those and Bruno JSON reports with `docs/openapi.yaml`; `reliability.mjs` stops and restarts each dependency. `chat-recovery.mjs` does the same around chat (NATS, Centrifugo, app, database) and checks its database invariants (`--invariants` for those alone). Keep reports outside the repo, they hold tokens.
- **Contract test (Microcks)**: `docker compose --profile tools up -d microcks` in `INFRA\platform-infra` (UI on `localhost:8585`).

## Configuration

`application.properties` contains no environment-specific value except the default profile (below). Each one is a placeholder resolved from the environment: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `ADMIN_PASSWORD` (all required, no default, startup fails without them), plus `UNLEASH_URL`, `UNLEASH_API_TOKEN` (the backend token; blank URL: every flag has its default), `PORT` (8080), `DB_SCHEMA` (`platform`), `ADMIN_USERNAME` (`admin`) and `OIDC_ISSUER_URI`, `OIDC_JWKS_URI` (both required; the audience is fixed to `platform-core`), `HIBERNATE_STATISTICS` (`false`; `.env.example` turns it on for local tuning), the telemetry settings below, `DB_POOL_SIZE` (10 connections per instance; the chat workers use up to 4) and the chat settings under "Chat".

`application.properties` sets `spring.profiles.active=local`, so `local` is the default profile everywhere unless `SPRING_PROFILES_ACTIVE` overrides it. `application-local.properties` does one thing: an optional import of `.env` from the working directory. That is why the app must be started from the repo root locally, and why a deployed environment should either have no `.env` in its working directory or set another profile. Docker Compose reads the same `.env` for variable substitution, but overrides `DB_URL` (container host name `platform-db-local`) and `PORT`. A new setting needs a placeholder in `application.properties` and a line in `.env.example`.

## Gateway

The app sits behind Traefik in every environment. Two routes exist for the same host name `api.platform.localhost`:

- `INFRA\platform-infra\traefik\routes\platform-core.yml`: a file-provider route to the host process at `host.docker.internal:8081`. Its port must equal `PORT` in `.env`.
- Labels on the `app` service in `docker-compose.yml`: a higher-priority route to the container, so the container wins while it is running.

`server.forward-headers-strategy=native` makes the app trust `X-Forwarded-*` from private-network proxies, which is what makes the server URL in the OpenAPI spec come out as the gateway address.

## Chat

All of it is `chat.internal` (contract: `docs/openapi.yaml`). Customers use `/api/v1/chat/widget/**` with `X-Chat-Session`; agents and administrators use `/agents/me/**` and `/workspaces/**`. One use case is one tenant transaction, entered through `ChatScope`; **no NATS or HTTP call inside it**.

| Setting | Default | Meaning |
|---|---|---|
| `CHAT_SESSION_TTL` | `24h` | Lifetime of a customer session |
| `CHAT_ANONYMOUS_LIMIT`, `CHAT_ANONYMOUS_WINDOW` | `100`, `1m` | New conversations anonymous visitors of one widget site may open per window; then 429 `CHAT_SITE_BUSY` |
| `CHAT_STAFF_ORIGINS` | blank | Other browser origins (comma-separated) for the staff routes |
| `CHAT_OFFER_TTL` | `30s` | How long an agent may answer an offer |
| `CHAT_PRESENCE_LEASE` | `45s` | How long one heartbeat keeps an agent connected |
| `CHAT_WORKERS_ENABLED` | `true` | Whether this instance runs the background loops |
| `NATS_URL`, `NATS_USER`, `NATS_PASSWORD` | blank | Blank URL: nothing is published; blank user: no authentication |
| `CENTRIFUGO_API_URL`, `CENTRIFUGO_API_KEY`, `CENTRIFUGO_TOKEN_SECRET`, `CENTRIFUGO_PUBLIC_URL` | blank | All four or realtime is off (tokens answer 503); the secret is at least 32 bytes |
| `CHAT_BOOTSTRAP_RATE`, `CHAT_WIDGET_RATE` | 5, 50 | Gateway rate limits per second, compose labels only. On stage (`docker-compose.stage.yml`) opening a chat is limited per minute instead: `CHAT_BOOTSTRAP_RATE_PER_MINUTE`, 10 |

**Widget settings.** `GET /api/v1/chat/widget/config?key=` is public: the tenant comes from the key, there is no session and no `Origin` check, and it answers `Cache-Control: public, max-age=60` (set by the controller, so Spring Security adds no `no-cache`), so what staff save with `PUT .../widget-sites/{siteId}/config` shows within 60 s. The check of names and values is structural only (`Payloads.NewWidgetConfig`); the widget validates what each value means.

**Background loops** (`ChatWorkers`, one virtual thread each, every instance): dispatcher, offer expiry, presence sweeper, outbox relay, realtime consumer. They find work in `chat_pending_work` (a producer marks it due as the last statements of its transaction, `Outbox.due`) and are kept apart by row locks; nothing is kept in memory. A tick must end within 10 s: stopping does not interrupt. Tests switch them off and call `tick()`.

An agent who lets two offers in a row run out within 10 minutes is set `AWAY` (`OfferExpiry`): a heartbeat only says the browser is open, not that anybody is there.

**Events.** Every state change inserts into `chat_outbox` in its own transaction (ids only, never text). `OutboxRelay` claims rows with a 30 s lease, publishes to JetStream stream `CHAT_EVENTS_V1` (`chat.v1.<type>`, `Nats-Msg-Id` = event id) and marks them PUBLISHED on acknowledgement: at least once. A failure backs off up to 60 s; after 30 attempts the row is `DEAD` (ERROR log, `chat.outbox.dead`). While NATS is down nothing is claimed. `NatsGateway` declares the stream and the durable consumer `chat-realtime`, and leaves a stream of that name with other subjects alone.

To publish `DEAD` events again, an operator runs this as a database administrator (the second statement marks the work due):

```sql
UPDATE platform.chat_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now() WHERE tenant_id = '<tenant>' AND status = 'DEAD';
UPDATE platform.chat_pending_work SET due_at = now() WHERE tenant_id = '<tenant>' AND kind = 'OUTBOX';
```

**Realtime.** `RealtimeConsumer` maps each event to channels (`RealtimeRouting`) and sends it through Centrifugo's `/api/batch`; after 40 deliveries (about 20 minutes) it is dropped, counted in `chat.realtime.dropped`, and clients catch up over REST. A supervisor, enrolled as an agent or not, also gets every inbox channel of the workspaces they supervise (those push `queue.changed` only). `POST .../realtime/token` answers an HS256 token (5 min) whose `channels` claim subscribes the client server side: `chat:tenant:{t}:contact:{c}`, `...:agent:{user}`, `...:inbox:{inbox}`. Clients never subscribe themselves. Revoking a customer session and taking an agent out of an inbox disconnect the live connection (code 4000, so the client reconnects and asks for a new token, which checks access; best effort). The application starts and serves chat with NATS or Centrifugo down.

## gRPC

Every operation the web apps call through the BFF is also served over gRPC, 76 RPCs: identity, tenancy,
organization, entitlement, feature and chat staff (`src/main/proto`, port `GRPC_PORT` 9095, gateway
`grpc.platform.localhost`, not public on stage). `config/GrpcSecurityConfig` refuses every RPC it does not list,
and repeats the platform-administrator rule that REST has by URL. Adapters validate what controllers validate and
hold no rule. `GRPC_REFLECTION_ENABLED` is off by default. Read the `grpc-adapters` skill before changing it.

## Telemetry

Off or local unless the environment says otherwise; collected by `INFRA\platform-infra` (`docs/observability` there).

- Metrics: `/actuator/prometheus`, without a password only on `METRICS_PORT` (`TelemetryConfig`, `SecurityConfig`). Never route that port.
- Traces (in the native image the exporter is always built in, so `TRACING_EXPORT_ENABLED` only matters on the JVM): `TRACING_EXPORT_ENABLED`, `OTLP_TRACES_ENDPOINT`, `TRACING_SAMPLE_RATE`.
- Logs: ECS JSON to `LOG_FILE` when set; the container logs ECS to stdout.
- Metric tags must stay bounded: no tenant, user or record ids. Never log or tag personal data, tokens or request bodies.

## Database

Schema and database are both named `platform` and belong to `DB\platform-db`. This service never creates or alters anything: `ddl-auto=none`, no migration tool, no SQL files. A needed table, column or grant is a change in that repo.

The app logs in as `platform_app` (data access only), a member of `platform_app_rw`, whose rights are granted **table by table** in platform-db's migrations: a table may be read-only (the reference tables) or have no `DELETE`. Check its `*_grant.sql` before writing to it. The role carries session limits set in platform-db's `deploy/ops/bootstrap/roles.sql`: `statement_timeout` 60 s (keep the JDBC `socketTimeout` above it), `lock_timeout` 10 s and `idle_in_transaction_session_timeout` 60 s.

Tables use `uuid` ids and `timestamptz`; the audit column is `updated_by`. Tenant-owned tables carry `tenant_id` and have forced row-level security keyed on the session setting `app.tenant_id`, set per transaction with `set_config('app.tenant_id', ?, true)`; without it `platform_app` sees no rows. `tenant` is scoped to its own `id`. `platform_user`, `external_identity` and the reference tables are global. A user's own memberships and tenants are readable through `app.user_id` while no tenant is set.

## Architecture

Each top-level package is a Spring Modulith module; `ModularityTest` fails on a cycle or on use of another module's internals. `identity` exposes `IdentityFacade` and `IdentityPrincipal`. `tenancy` (depends on identity) exposes `TenantAccess` and `TenantContext`: all work inside a tenant goes through them. Gating a feature takes three checks: permission (`authorization`), entitlement (`entitlement`, PostgreSQL) and rollout (a flag through OpenFeature, `feature`); a flag alone never grants anything. `authorization` depends only on `problem`; `tenancy` and `organization` ask it and never evaluate roles themselves. `tenancy` also offers `TenantAudit`, `IdempotencyKeys` and the `TenantMembershipRevoked` event. `tenancy` also has `TenantWork`, the tenant transaction without a membership check, for chat customers and workers. `chat` depends on the others and nothing depends on it; all of it is `chat.internal`, explicit SQL over `JdbcClient`. Its staff and customer use cases enter through `ChatScope`; refusals are `ChatError` (problem `code` `CHAT_*`). `organization` exposes nothing: a tenant role applies everywhere in the tenant, an organization admin's also in its workspaces, and entering a workspace needs explicit membership. The rest of each module is in its `internal` package.

The service keeps no in-process state (no cache, counter or session), so several instances can run.

### Security

`SecurityConfig` defines seven ordered filter chains: `/bootui/**` (dev console), Swagger/OpenAPI paths (only when `app.docs.enabled=true`), `/api/v1/chat/widget/**`, `/api/v1/public/**` (published design-system files and fonts: GET, HEAD and OPTIONS only, any origin, no token read or needed, no cookie, CSRF off; the tenant comes from `design_system_directory`), the other `/api/v1/chat/**` (as `/api/**`, plus CORS for `CHAT_STAFF_ORIGINS`), `/api/**`, and everything else. The widget chain is the one exception to the rules below: chat customers need no Keycloak token (optional at bootstrap), no cookie is read or set so CSRF is off, and any CORS origin is answered; the application checks the `X-Chat-Session` token and the widget site's `Origin` itself (adr-001). `/api/**` needs a Keycloak access token (signature, expiry, issuer, audience and `typ: Bearer`). Errors are RFC 9457 problem details. `/api/v1/tenants/**` additionally needs the realm role `platform-admin`, except `entitlements`, `capabilities` and `support-settings` under a tenant, which are for its members; nothing else is read from the token about tenants. Spring exempts bearer requests from CSRF. The last chain is stateless with HTTP Basic: health and info are `permitAll`, `/actuator/prometheus` is open on the metrics port only, other actuator endpoints require the in-memory `admin` user (password from `ADMIN_PASSWORD`), and every other path is `denyAll`, so a new path prefix outside `/api/**` must be opened in `apiSecurityChain` on purpose. It sends a strict `default-src 'none'` CSP and the two UI chains a relaxed same-origin one, so a new browser-rendered path needs its own matcher or it will render blank. CSRF protection is on for every other chain with no exemption (`csrf.spa()`): any read sets the `XSRF-TOKEN` cookie, and every POST, PUT, PATCH or DELETE must send it back in `X-XSRF-TOKEN`, or gets 403. A non-browser client may use any matching cookie and header pair. `AllowHeaderFilter` strips TRACE/TRACK from `Allow` headers.

### Native image

Reflection is not free here. A JSON request or response type that Spring cannot infer from a controller signature must be registered (`@RegisterReflectionForBinding` or a `RuntimeHintsRegistrar`), or it works on the JVM and fails in the native binary. Arrays are reflective too: Hibernate creates `UUID[]` for `uuid` ids at startup, and without a hint the binary crash-loops while every JVM test stays green. Unit tests cannot catch this class of failure, so after changing entities, dependencies or JSON types build the container (`docker compose build app`) and start it. `@ConditionalOnProperty` (such as `app.docs.enabled`) is evaluated when the native image is built, not when it starts. There is no Lombok or Kotlin.

### OpenAPI

`springdoc.paths-to-match=/api/**` hides everything else from the spec. Microcks pairs a request with its expected response by example name, so every `@ExampleObject` on a parameter and on its response must share the same name.

## Tests

`IdentityIT`, `TenancyIT` and `PoolIsolationIT` run on the real schema (ddl and dml) with a test signing key. The API contract is `docs/openapi.yaml`, compared with the served spec by `TenancyIT`. `config` has unit tests (`SecurityConfigTest` runs the real filter chains with MockMvc). `PlatformServiceApplicationTests` is a wiring smoke test on the `test` profile (in-memory H2 with `create-drop`); H2 has no row-level security, so it proves nothing about a schema mapping.

A mapping or query is proven only by an `*IT` test (`mvn verify`, needs Docker) on `PlatformDatabase`: a Postgres 18 Testcontainer with platform-db's migrations from `PLATFORM_DB_MIGRATIONS_DIR` (default `../../DB/platform-db/db/migrations`), skipped when that directory is missing. Chat's event tests (`ChatEventsIT`) also start NATS and Centrifugo containers at platform-infra's versions, behind a TCP proxy that a test can cut. Like `roles.sql`, it makes `platform_app` a member of `platform_app_rw`, so grants are the real ones.
