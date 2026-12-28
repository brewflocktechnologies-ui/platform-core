---
name: grpc-adapters
description: Use when adding or changing a gRPC RPC, a .proto file, gRPC security or error mapping in platform-core, or when a REST rule changes on an operation that gRPC also serves.
---

# gRPC adapters

gRPC is a second inbound adapter over the same use cases as REST. An adapter maps, validates and calls; it holds
no rule and no SQL. Design and scope: `docs/features/protobufimpl-proposal.md`.

## Adding an RPC

1. `.proto` under `src/main/proto/platform/<context>/v1`; field numbers never reused (`reserved`), enum zero is
   `*_UNSPECIFIED`. `buf lint`, `buf format -d`, `buf breaking --against ".git#branch=origin/dev"`.
2. Adapter `@Service extends ...ImplBase` in the module, in the package that can see the service (as
   `OrganizationGrpcService`).
3. **Rule in `config/GrpcSecurityConfig`.** Unlisted methods are refused. If REST limits the path by URL in
   `SecurityConfig` (platform administrators), repeat it here: the services check no role.
4. **Validation.** The use cases trust their input. Validate with the controller's records or
   `GrpcRequests.Paging` / `IdempotencyKey` for every constraint the controller puts on a parameter.
5. Tenant: `GrpcRequests.tenant()` (metadata `x-tenant-id`). Token: `GrpcRequests.token()`.
6. Test in `GrpcIT`: same result as REST, each refusal, another tenant, a non-member.

## Gotchas

- A refusal is a `DomainException`; `GrpcErrors` maps it. Do not throw statuses from a use case.
- A native image needs reflection hints for generated messages (`GrpcNativeHints`). JVM tests cannot see a
  missing one: build the container and call the RPC.
- Traefik reaches the container with `h2c`; a buffering middleware breaks gRPC.
- A router on a container with two Traefik services must name its service.
- Go stubs: `dev-tools/grpc-interop` (`buf generate ../..`, local plugins only: nothing is sent to a registry).

## Not exposed on purpose

The chat widget and public design-system routes are for browsers (Origin, ETag, gateway rate limits).

## Trying it

`BRUNO/gRPC`, run in order in the Bruno app (`bru run` skips gRPC). A new or changed RPC needs its request there.

## Gotchas of the native binary (every JVM test stays green)

- A record validated by hand (`requests.valid(...)`) needs `@RegisterReflectionForBinding`; without it the binary
  finds no constraint and accepts anything.
- grpc-java creates `LongAdder` by name (`GrpcNativeHints`); without it the server does not start.
- Traefik routes to the container only once Docker reports it healthy: 404 until then.
