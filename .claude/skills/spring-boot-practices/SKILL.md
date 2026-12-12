---
name: spring-boot-practices
description: Use when adding or changing a Spring bean, service, repository, configuration class, property, transaction boundary, exception handler, event or dependency in platform-core, when an import from a Spring Boot 3 example does not resolve, when a transactional method silently does nothing, or when a query returns no rows although the data exists.
---

# Spring Boot practices in platform-core

Spring Boot 4.1 on Java 25, Spring MVC on virtual threads, Spring Data JPA, native image. Read `CLAUDE.md` first: it holds the facts. This skill holds the rules that follow from them.

## Boot 4 is not Boot 3

Most examples online are Boot 3. Before copying one:

- `@MockBean` and `@SpyBean` are gone. Use `@MockitoBean` and `@MockitoSpyBean` from `org.springframework.test.context.bean.override.mockito`.
- JSON is Jackson 3: packages start with `tools.jackson`, not `com.fasterxml.jackson.databind`. Only the annotations kept the old package.
- Boot's own modules and test slices were split and their packages moved. If an import does not resolve, look the class up in the current Boot documentation or the dependency jars. Do not add a Boot 3 artifact to make it compile.
- Versions come from the Boot parent and the two BOMs in `pom.xml`. Add a dependency without a version when the BOM manages it.

## Layers

| Layer | Does | Does not |
|---|---|---|
| Controller | Bind and validate input, call one service method, map exceptions to `ErrorResponse` | Touch a repository, open a transaction, contain a rule |
| Service | Own the transaction and the rule | Know about HTTP types |
| Repository | One query per method, tenant filter in every query | Contain decisions |
| Entity | Guard its own state changes (`ChatConversation.assignTo`) | Call a repository or service |

## Transactions

- `@Transactional` on the service method, `readOnly = true` for reads.
- The first statement of every transactional service method is `tenantSession.apply(tenantId)`. Without it row-level security returns no rows and rejects inserts.
- `AgentAssignmentService.tryAssign` is deliberately not `@Transactional` and returns `false` instead of throwing: it runs inside the caller's transaction, and a bulk run can try the next agent without its transaction being marked rollback-only. Do not add `@Transactional` or `REQUIRES_NEW` to it; a second connection has no `app.tenant_id` and waits on the rows the caller locked.
- A `@Transactional` method called from another method of the same bean gets no transaction of its own (the call bypasses the proxy). Put the annotation on the method that other beans call.
- Never catch an exception inside a transaction and carry on unless the code that threw is known not to have marked it rollback-only.
- Keep transactions short: no HTTP call, no sleep, no user-sized loop inside one. The `platform_app` role cancels a statement after 60 s and a lock wait after 10 s.
- Concurrency is solved in SQL: a conditional `UPDATE` that returns the row count, `PESSIMISTIC_WRITE`, `SKIP LOCKED`, a unique index. Not with `synchronized`, not with in-memory state. Several instances run.

## Configuration

- No literal host, port, credential or URL in `application*.properties` or Java. A new setting is a `${PLACEHOLDER}` in `application.properties` plus a line in `.env.example` (skill `fifteen-factor-review`).
- Inject settings through constructor parameters with `@Value` (as `SecurityConfig` does) or a `@ConfigurationProperties` record when there are several.
- `@ConditionalOnProperty` is evaluated when the native image is built, not when it starts. Do not use it for something that must differ between deployments of one binary.
- A new path prefix is denied until it is opened in `SecurityConfig.apiSecurityChain`.

## Errors

- Throw `ResourceNotFoundException` (404) or `AllocationException` (400) from the service. Handlers live in `AllocationController`; data-access races are already mapped to 409.
- Never return an exception message that came from the database or a stack trace. `ErrorResponse` carries one sentence written for the caller.

## Events

Publish a record through `ApplicationEventPublisher` inside the transaction. A listener that has side effects must be a `@TransactionalEventListener` (or Modulith's `@ApplicationModuleListener`), otherwise it runs before commit and acts on data that may roll back.

## Data access

Schema, mapping and query rules are in skill `mapping-entities-to-platform-db`. Endpoint, OpenAPI and native-hint rules are in skill `adding-api-endpoint`.

## Common mistakes

| Symptom | Cause |
|---|---|
| Query returns nothing, data exists | `tenantSession.apply` missing, or the call runs outside a transaction |
| Change to an entity is not saved | A `@Modifying` query with `clearAutomatically` detached it, or the method is not transactional |
| Works on the JVM, empty JSON or failure in the container | Missing native-image hint |
| New endpoint returns 401 or a blank page | Path not opened in `SecurityConfig`, or the strict CSP of the API chain applies |
