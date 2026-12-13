---
name: adding-api-endpoint
description: Use when adding or changing a REST endpoint, request parameter, response DTO or error response in platform-core, when a Microcks contract test fails, when a response serializes on the JVM but is empty or fails in the native image, or when a browser page behind the gateway renders blank.
---

# Adding or changing an API endpoint

An endpoint here has four consumers besides its caller: the native image, the OpenAPI spec, the Microcks contract test, and the gateway. Each has a rule that compiles fine when broken.

## Before you start

Every `/allocation/**` endpoint acts for one tenant. Take it as a controller parameter `@CurrentTenant UUID tenantId` (resolved from the `X-Tenant-Key` header) and pass it to the service, which must call `TenantSession.apply(tenantId)` first in its transaction. All ids are `UUID`. For a new table or column see skill `mapping-entities-to-platform-db`.

## Checklist

1. **Response and request types: nested records in the controller.** `AllocationHints` registers every nested class of `AllocationController` for reflection, so a nested record needs no registration. Add it to the `@ValueSource` list in `AllocationHintsTest`. A DTO declared anywhere else must be added to `@RegisterReflectionForBinding` on `PlatformServiceApplication`, otherwise the native binary returns `{}` or fails while the JVM build works. A new controller needs its own hints (extend `AllocationHints` or list its classes in the annotation).
2. **Errors keep one shape:** `ErrorResponse(String error)`, mapped with `@ExceptionHandler` (400 for `AllocationException` and bad parameters, 404 for not found, 409 for a lost race). Do not return ad-hoc maps or let exceptions become the default 500 body.
3. **OpenAPI examples are the contract.** Microcks pairs a request with its expected response by example name. Every `@ExampleObject` on the endpoint's parameters and on one of its responses must use the same name. Use `success` on the 200 response. `/assign` and `/unassign` are the exceptions: they name their 404 case `not-found` because a successful call changes database state and cannot be replayed. Add an `X-Tenant-Key` header example under the same name, and reuse the id constants at the top of the controller. An endpoint with a missing or differently named example is silently not contract-tested.
4. **Document every status code** the endpoint can return with `@ApiResponse`, including the `ErrorResponse` ones.
5. **Path under `/allocation/**`** is public and documented automatically. Any other prefix needs a change in two places: `springdoc.paths-to-match` in `application.properties` (or it is absent from the spec) and the matchers in `SecurityConfig.apiSecurityChain`, which denies every path it does not list.
6. **Anything a browser renders** (HTML, a UI) gets the strict API policy `default-src 'none'` and shows a blank page. Give it its own `SecurityFilterChain` with the relaxed UI policy, like the Swagger chain.
7. **Never build absolute URLs from the request host or port.** The app sits behind Traefik; rely on `server.forward-headers-strategy` and relative links.
8. **No in-memory state.** The service holds none, so several instances can run. State goes in Postgres.
9. **Tests:** a Mockito unit test for the controller method (existing style, constructs the controller directly), a case in `AllocationIT` for anything that reads or writes the database, plus, for anything touching security, headers or status mapping, a MockMvc case in the style of `SecurityConfigTest`.
10. **Refresh the checked-in spec** and commit it with the code. With the app running: `curl.exe -s -f http://api.platform.localhost/v3/api-docs -o openapi.json`. `.\microcks-import.ps1` does the same download and then uploads to Microcks; run it only when Microcks is up (`docker compose --profile tools up -d microcks` in `INFRA\platform-infra`), otherwise it rewrites `openapi.json` and then exits with an error.

## Verify

```powershell
mvn test
# in a second terminal or in the background, since it blocks:
mvn spring-boot:run -Plocal
curl.exe -i "http://api.platform.localhost/allocation/<path>"
curl.exe -s http://api.platform.localhost/v3/api-docs
```

The native build (`mvn clean -Pnative native:compile -DskipTests` with a GraalVM JDK, or `docker compose up --build`) is the only proof of item 1. If it was not run, say so.
