---
name: adding-api-endpoint
description: Use when adding or changing a REST endpoint, request parameter, response DTO or error response in platform-core, when a Microcks contract test fails, when a response serializes on the JVM but is empty or fails in the native image, or when a browser page behind the gateway renders blank.
---

# Adding or changing an API endpoint

An endpoint here has four consumers besides its caller: the native image, the OpenAPI spec, the Microcks contract test, and the gateway. Each has a rule that compiles fine when broken.

## Checklist

1. **Response and request types are records.** One that Spring cannot infer from a controller signature needs `@RegisterReflectionForBinding`, otherwise the native binary returns `{}` or fails while the JVM build works.
2. **Errors keep one shape,** mapped with `@ExceptionHandler`. No ad-hoc maps, no default 500 body, no database message or stack trace in a response.
3. **OpenAPI examples are the contract.** Microcks pairs a request with its expected response by example name: every `@ExampleObject` on the parameters and on one response must use the same name (`success` for the 200). An endpoint with a missing or differently named example is silently not contract-tested.
4. **Document every status code** the endpoint can return with `@ApiResponse`.
5. **Open the path in `SecurityConfig.apiSecurityChain`,** which denies every path it does not list. Only paths under `/api/**` appear in the spec (`springdoc.paths-to-match`).
6. **Anything a browser renders** (HTML, a UI) gets the strict API policy `default-src 'none'` and shows a blank page. Give it its own `SecurityFilterChain` with the relaxed UI policy, like the Swagger chain.
7. **Never build absolute URLs from the request host or port.** The app sits behind Traefik; rely on `server.forward-headers-strategy` and relative links.
8. **No in-memory state.** State goes in Postgres.
9. **Tenant data** is read and written only in a transaction that has set `app.tenant_id` (skill `mapping-entities-to-platform-db`).
10. **Tests** (skill `test-driving-changes`), and a `.bru` file in `BRUNO`.

## Verify

```powershell
mvn test
# in a second terminal or in the background, since it blocks:
mvn spring-boot:run -Plocal
curl.exe -i "http://api.platform.localhost/api/<path>"
curl.exe -s http://api.platform.localhost/v3/api-docs
```

The native build (`mvn clean -Pnative native:compile -DskipTests` with a GraalVM JDK, or `docker compose up --build`) is the only proof of item 1. If it was not run, say so.
