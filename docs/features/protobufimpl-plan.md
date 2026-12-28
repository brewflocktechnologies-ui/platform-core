# gRPC slice (phases 0 to 2): implementation plan

Spec: `protobufimpl-proposal.md` (approved: "Approve the slice", 2026-12-27). Executed in this session (native).
No commit, push or pull request until asked. Branch name needs a Plane key.

## Global constraints

- REST, `docs/openapi.yaml` and `platform-db` do not change. No existing business rule is rewritten.
- Netty on `GRPC_PORT` (9095; the proposal said 9090, which Prometheus publishes), plaintext inside Docker. Reflection off unless `GRPC_REFLECTION_ENABLED=true`.
- Default deny: an RPC without a rule in `config/GrpcSecurityConfig` is refused.
- Tenant: metadata `x-tenant-id`; it only selects. Max inbound message 64 KiB.
- Generated code: `com.brewflock.contracts.<context>.v1`, never committed, never edited.

## Review focus

1. Platform-admin RPC with an ordinary user's token: `PERMISSION_DENIED`.
2. Tenant of another user, missing or non-UUID `x-tenant-id`: refused, never data.
3. Blank or 201-character name, short idempotency key, size 101: `INVALID_ARGUMENT`, nothing written.
4. ID token, expired token, no token: `UNAUTHENTICATED`.
5. Unexpected exception: `INTERNAL` with a constant message.

## Layout

| File | Responsibility |
|---|---|
| `src/main/proto/platform/{identity,tenancy,organization}/v1/*.proto`, `buf.yaml` | Contracts |
| `.../grpc/GrpcRequests.java` | UUID, page, validation and `x-tenant-id` helpers for adapters |
| `.../grpc/GrpcErrors.java` | `DomainException` and others to status plus `google.rpc.ErrorInfo` |
| `.../grpc/GrpcNativeHints.java` | Native reflection hints for generated messages |
| `.../config/GrpcSecurityConfig.java` | JWT and one rule per RPC |
| `.../identity/internal/IdentityGrpcService.java` | `GetMe` |
| `.../tenancy/internal/grpc/TenancyGrpcService.java` | `ListMyTenants`, `ListTenants` (admin) |
| `.../organization/internal/OrganizationGrpcService.java` | get, list, create (same package as the service) |
| `dev-tools/grpc-interop/` | Go client, stubs generated from the same files |

## Tasks

### 1. Foundation and `GetMe`
Add `spring-boot-starter-grpc-server`, the server test starter and the protobuf plugin; `GRPC_PORT` and
`GRPC_REFLECTION_ENABLED` in `application.properties` and `.env.example`; tests use port 0.
Test first: `GrpcIT.getMeReturnsTheSameUserAsRest`, `refusesMissingAndIdTokens`.
Verify: `mvn clean verify`, `buf lint`.

### 2. Native gate
Build `platform-core:grpc-gate`, run it beside the running container (chat workers off), call `GetMe` with a real
Keycloak token and without one. **Stop and report if it cannot be made to work.**

### 3. Slice
Organization and tenancy RPCs with parity tests in `GrpcIT`: `createIsIdempotentAndAudited`,
`refusesInvalidInput`, `refusesAnotherTenant`, `tenantListIsForPlatformAdmins`.

### 4. Delivery
Compose labels (name the service on the existing routers, add an h2c route), Traefik host route in
`platform-infra`, Go client, `grpc-adapters` skill, `CLAUDE.md` section, `.env.example`, Dockerfile `EXPOSE`.
Verify: Go client through the gateway, including refusal codes and a deadline; independent security review.

## Phase 3, first module: tenancy and organization (2026-12-28)

All 35 remaining tenancy and organization operations are served, so 41 RPCs in all. The user chose one module
first, then a review. Still REST only: entitlement, feature, design-system administration, chat staff, user search
(`/platform/users`), and by design the chat widget and public design routes.

## Everything the web apps call (2026-12-28)

76 RPCs: the 41 above plus platform user search, subscription (2), capabilities and support settings (3) and chat
staff (29). Every refusal carries an ErrorInfo with the refusal's `kind`. REST only, because no web app calls them
through the BFF or they are for browsers: widget and public design routes, design-system administration, two
feature reads and a widget site's settings.

