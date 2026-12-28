# gRPC / Protobuf for platform-core: analysis and proposal

Date: 2026-12-27. Source request: `docs/features/protobufimpl.txt`. Status: **waiting for approval; nothing implemented**.

## Recommendation

Do not do the full migration yet. Build the gRPC foundation and one thin slice (about 5 RPCs), prove it in the
native image and with a Go client, then stop and decide whether to go further.

Why: **no service calls platform-core in a way gRPC would replace today.** Both BFFs are generic byte-for-byte
proxies of `/bff/api/**`, with one typed call (`GET /api/v1/me`). The Go BFF, which serves the web apps on this
machine, forbids gRPC in its rules and must answer exactly like the Java one. Moving it to gRPC means writing a
JSON-to-gRPC translator for every route: a second project, with its own risk, for no user-visible gain.

If no consumer (a BFF, an AI or knowledge service, a channel integration) is expected soon, the honest choice is to
write one ADR and build nothing.

## What the request asks for

gRPC as a second inbound adapter beside REST (REST stays), over the same use cases, with versioned `.proto` files,
Buf, Java and Go generation, security and tenant parity, tracing, metrics, health, deadlines, Docker, tests including
a real Go client, six new skills, about 30 documents, and five reviewers.

## Where the request does not match the repository

| Request says | Repository has |
|---|---|
| Modules channel, customer, conversation, messaging, routing, assignment, agent, handoff, audit | `identity`, `tenancy`, `organization`, `entitlement`, `feature`, `authorization`, `chat`, `designsystem`, `problem`, `config`. Conversations, messages, agents and assignment are inside `chat`. No handoff or AI agent |
| Preserve Flyway history, JPA entities | Schema lives in `DB\platform-db`; chat is explicit SQL |
| Spring Modulith event publication registry | Not used; `chat` has its own outbox |
| Keep the gRPC port private | Platform contract: every service is reached through Traefik, no published ports |
| Reuse a `platform-contracts` repository if it exists | It does not; no `.proto` or Buf file anywhere |
| Six new skills, about 30 documents | 14 repo skills exist. Proposed: one `grpc-adapters` skill, this document plus one progress/DoD file |
| Do not stop after the plan | The current instruction is to stop for approval |

## How it fits the current code

- **115 REST operations:** chat 44, organization 24, designsystem 22, tenancy 16, feature 5, entitlement 2, identity 2.
  The 12 chat widget and 5 public design operations are for browsers on other sites (Origin checks, ETag, gateway
  rate limits) and should stay REST only.
- **Use cases are reusable.** Services take the Spring `Jwt` and tenant id; `TenantAccess` checks membership and
  permission in the database on every call. A gRPC adapter with JWT authentication passes the same `Jwt`, and
  `x-tenant-id` metadata only selects, as the header does now.
- **Adapters live inside each module** (`<module>.internal.grpc`), because services are package-private.
  Generated code goes in a package outside `com.brewflock.platformservice` so Modulith does not treat it as a module.
- **Boot 4.1 has first-party gRPC:** `spring-boot-starter-grpc-server` (grpc-java 1.84.1, protobuf 4.36.2); the
  starter parent already configures `io.github.ascopes:protobuf-maven-plugin`. No version upgrades needed.

## Risks

1. **High: the platform-admin rule exists only in the HTTP filter chain.** `/api/v1/tenants/**`,
   `/api/v1/platform/**` and the design-system catalog are protected by URL matchers in `SecurityConfig`; no service
   checks the role. A gRPC adapter over them would be open to any signed-in user unless it repeats the rule, with a
   test per method. Default deny for every RPC without a declared rule.
2. **High: validation is in the controllers.** Services trust their input. An adapter that calls them directly skips
   size, pattern and range checks. Each exposed operation needs its constraints on a shared command record that both
   transports validate.
3. **Native image.** Spring Boot states no native support for its gRPC server, and reachability metadata lags
   (`grpc-services` listed up to 1.83.1). JVM tests will not show this. Phase 1 gates on a running container.
4. **Gateway.** Today's protections (64 KiB and 16 KiB body limits, chat rate limits) are Traefik rules on HTTP
   routes. A new route or port needs its own limits.
5. **Error parity.** `DomainException` has 8 kinds; `CONFLICT` covers duplicate, lock and state conflicts
   (`ALREADY_EXISTS`, `ABORTED`, `FAILED_PRECONDITION`). Stable `code` values travel in `google.rpc.ErrorInfo`.
   Some refusals are `ResponseStatusException` in chat payloads.
6. **Cancellation is partial.** A cancelled call does not interrupt a running JDBC statement; `statement_timeout`
   (60 s) is the bound. Do not promise more.
7. **Retries.** Only some creates are idempotent (`Idempotency-Key`, chat `clientMessageId`). Do not enable
   automatic client retry for the others.
8. **Two contracts to keep.** Every API change then touches OpenAPI, Bruno and `.proto`. This is the lasting cost of
   full parity.

## Decisions for you (with my default)

| # | Question | Default |
|---|---|---|
| 1 | Scope: slice and gate, full parity, or ADR only? | Slice and gate |
| 2 | Who will be the first real consumer? | Must be named before Phase 3 |
| 3 | Netty on its own port, or servlet mode on the HTTP port? | Netty (9095; 9090 is taken by Prometheus): known native metadata, separate limits and security. Servlet mode reuses the filter chain and route but is unproven natively |
| 4 | Route through Traefik (h2c, `grpc.platform.localhost`) or direct on the Docker network? | Traefik, per the platform contract |
| 5 | Where do contracts live? | `platform-core/src/main/proto`; Go generates from this repo with Buf (git input), no copy. Extract a repo at the second producer |
| 6 | TLS | None inside the local Docker network; TLS at the gateway on a server; mTLS later (no certificate infrastructure) |
| 7 | Plane work item | Needed for the `story/<KEY>` branch before any code |

## Phases

Each phase is one pull request against `dev`. Every phase keeps `mvn clean verify` green, leaves REST and
`docs/openapi.yaml` unchanged, and changes nothing in `platform-db`.

### 0. Baseline and decisions
Run `mvn clean verify` and a container build; record failures that already exist. Write the ADRs for the table above.
**Done when:** results are recorded and decisions 1 to 7 are answered.

### 1. Foundation with one RPC (`GetMe`)
Starter, `.proto` layout (`platform/identity/v1`), `buf.yaml` (lint, breaking), JWT security with the existing
decoder and role converter, default deny, error mapping, health, reflection off unless the environment turns it on,
tracing and metrics, graceful shutdown, message size limit.
**Done when:** `GetMe` works with a real Keycloak token on the JVM **and in the native container**; missing, expired
and wrong-audience tokens are `UNAUTHENTICATED`; `buf lint` passes; REST is unaffected. **If the native build cannot
be made to work, stop and report.**

### 2. Vertical slice
`ListMyTenants`; organization get, list and create (tenant metadata, permission, validation, idempotency, conflicts);
one platform-admin read (list tenants). Shared validated commands. A Go interop client under `dev-tools/`, generated
from the same files. Gateway route. `grpc-adapters` skill and `CLAUDE.md` section.
**Done when:** parity tests on the real schema (Testcontainers) show the same state, refusals and audit rows as REST;
cross-tenant and non-admin calls are refused; the Go client passes through the gateway, including error codes and a
deadline; independent security review has no open high finding.

**Gate: continue only with a named consumer.**

### 3. Expand by consumer need
Module by module (tenancy, organization, entitlement and feature, design-system administration, chat staff), only
the operations that consumer calls.
**Done per module when:** every RPC has parity, permission, tenant and validation tests; `buf breaking` passes.

### 4. Server readiness
TLS, load test, dashboards and alerts, rollback instructions.
**Done when:** load results and a rehearsed switch-off (one setting) are recorded.

### 5. Consumer adoption (separate task, other repository)
For the Go BFF: change its rules, decide how JSON answers stay identical, move route by route.

## Repositories that change

| Repository | Phases | Change |
|---|---|---|
| `BE\platform-core` | 0 to 4 | Everything above |
| `INFRA\platform-infra` | 2, 4 | h2c route and limits |
| `LOCAL\platform-local` | 1 to 2 | New settings, if any |
| `BE\BFF\platform-admin-bff` | 5 only | Rules and gRPC client; not part of this approval |
| `DB\platform-db`, `BE\platform-bff`, web apps | none | |

## Not verified

No build or test was run. Boot gRPC facts are from the official 4.1 documentation and Maven Central, not from a
build. Servlet-mode behaviour and native support are unproven until Phase 1.
