---
name: spring-modulith-modules
description: Use when adding a new domain or top-level package to platform-core, when one package needs a class from another, when ModularityTest fails with a cycle or "depends on non-exposed type" violation, when deciding whether to call another module's service or publish an event, or when adding an event listener, outbox or event publication registry.
---

# Spring Modulith modules in platform-core

Every direct sub-package of `com.brewflock.platformservice` is an application module: `allocation`, `tenant`, `config`. Spring Modulith 2.1 (`spring-modulith-starter-core`, BOM in `pom.xml`) checks the rules below in `ModularityTest`.

## The rules that are verified

1. **No cycles between modules.** Today: `allocation -> tenant`, `config -> nothing in the domain`. `tenant` must never import `allocation`.
2. **Only a module's API is visible to others.** The API is the public types in the module's base package. Anything in a sub-package (`allocation.internal`, `allocation.persistence`) is internal, even if public.
3. **Declared dependencies are respected**, once a module declares them.

```powershell
mvn test "-Dtest=ModularityTest"
```

Run it after adding a package, moving a class or adding a cross-package import.

## Adding a module

1. Create the package directly under `com.brewflock.platformservice`, named after the domain (`routing`, `queue`), not after a layer (`service`, `dto`).
2. Keep everything package-private except what another module must call. Usually that is one service, its result records and its events.
3. Put helpers in a sub-package when the base package grows; they become internal automatically.
4. State what the module may use, in `package-info.java`:

```java
@org.springframework.modulith.ApplicationModule(allowedDependencies = "tenant")
package com.brewflock.platformservice.routing;
```

5. Open its path in `SecurityConfig` and, for JSON types declared outside a controller, register reflection hints (skill `adding-api-endpoint`).

Expose a sub-package deliberately with `@NamedInterface("name")` on its `package-info.java`, and reference it as `"module :: name"` in `allowedDependencies`. Do not move a class into the base package just to make a violation go away.

## Call or event?

| Situation | Use |
|---|---|
| The caller needs the answer to continue, in the same transaction | A direct call to the other module's public service |
| Something happened and others may react; the caller does not care who | An event record published with `ApplicationEventPublisher` |
| Two modules would otherwise import each other | An event, or move the shared type down into the module both depend on |

`allocation` already publishes `ConversationAssignedEvent` and `ConversationUnassignedEvent`. Nothing listens yet.

## Listeners

Use `@ApplicationModuleListener` (`org.springframework.modulith.events`). It is `@Async` + `@Transactional(REQUIRES_NEW)` + `@TransactionalEventListener(AFTER_COMMIT)` in one annotation. Two consequences here:

- The listener runs in a new transaction on another thread, so it must call `tenantSession.apply(tenantId)` itself. The event therefore has to carry the tenant id.
- An event is lost if the process stops between commit and the listener. Guaranteed delivery needs the event publication registry (`spring-modulith-starter-jpa`), which needs an `event_publication` table. That table is a change in `DB\platform-db`, never created from this service; `ddl-auto` stays `none`.

## Testing a module

`@ApplicationModuleTest` (from `spring-modulith-starter-test`, already a test dependency) boots one module and its allowed dependencies; `Scenario` asserts on published events. It starts a Spring context with JPA, so on the `test` profile it runs against H2 without row-level security. Use it for wiring and events. Mapping and tenancy are proven only by `AllocationIT`.

## Not used here

Modulith's runtime observability, moments and externalized events (Kafka, AMQP) are not on the classpath. Adding one is a dependency decision: ask first.

## Common mistakes

| Mistake | Fix |
|---|---|
| Shared `common` or `util` module that everything imports | Put the type in the module that owns the concept; `tenant` owns tenancy |
| Public repository or entity used by another module | Expose a service method that returns a record |
| Listener with plain `@EventListener` doing database work | `@ApplicationModuleListener` |
| `config` importing domain classes to wire them | Put the wiring next to the domain (`TenantWebConfig` lives in `tenant`) |
