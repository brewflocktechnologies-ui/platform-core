---
name: writing-java-25-code
description: Use when writing or reviewing Java source in platform-core, when choosing between a record, class, enum or sealed type, when tempted to add Lombok, Kotlin, a preview feature or a ThreadLocal, when code uses synchronized or blocking calls on request threads, or when a language feature compiles on the JVM but the native image misbehaves.
---

# Writing Java 25 code in platform-core

The project compiles with `java.version` 25, runs requests on virtual threads and ships as a GraalVM native image. Those three facts decide which language features are welcome.

## Use

| Need | Use | In this repo |
|---|---|---|
| Value carrier: response, view, event, result | `record`, with a static factory when it is built from an entity | `AgentView.of(AgentProfile)`, `ConversationAssignedEvent` |
| Closed set of constants stored as text | `enum` mapped with `@Enumerated(EnumType.STRING)` | `Availability`, `AssignmentStatus` |
| Closed set of alternatives with different data | `sealed interface` + records, consumed by an exhaustive `switch` with no `default` | none yet; prefer it over a status field plus nullable fields |
| Branch on type or shape | pattern matching for `switch` and `instanceof`, record patterns | |
| Variable you must declare but do not read | unnamed variable `_` (catch parameter, lambda parameter) | |
| First, last or reversed element | `SequencedCollection` methods (`getFirst()`, `getLast()`, `reversed()`) | |
| Multi-line SQL or JSON | text block | every `@Query` in the repositories |
| Check arguments before `super(...)` | flexible constructor bodies (final in 25) | |
| Custom intermediate stream step | `Stream.gather` with `Gatherers` (final in 24) | |
| Immutable copies | `List.copyOf`, `Stream.toList()`, never expose a mutable collection from a record | |

## Do not use

- **Preview or incubator features.** The build has no `--enable-preview`, and native image support lags. In 25 that still excludes structured concurrency, primitive patterns in `switch` and stable values. String templates were removed from the language; do not write them.
- **Lombok and Kotlin.** Both are in `pom.xml`, no source uses them. Entities have hand-written accessors, value types are records. Do not start using either without asking.
- **Records as JPA entities.** Entities need a no-argument constructor and mutable state. Records are for what leaves the service.
- **`ThreadLocal` for request context.** The tenant is passed as an explicit `UUID tenantId` parameter and applied to the transaction by `TenantSession`. Keep it explicit; if a context value is ever needed, use `ScopedValue` (final in 25).
- **Thread pools for request work.** `spring.threads.virtual.enabled=true` already gives one virtual thread per request. Blocking JDBC on it is fine. Do not add `CompletableFuture.supplyAsync` or an executor to "speed up" a transactional method: the transaction and `app.tenant_id` are bound to the current thread's connection.
- **Reflection, dynamic proxies, `Class.forName`, resource lookups by computed name.** Each needs a native-image hint. A type that is serialized to JSON and is not a nested record of `AllocationController` must be added to `@RegisterReflectionForBinding` on `PlatformServiceApplication` (see skill `adding-api-endpoint`).

## House style

- Constructor injection, `final` fields, no field `@Autowired`.
- `Optional` only as a return type. `orElseThrow(() -> new ResourceNotFoundException(...))` at the service boundary.
- Ids are `UUID`, timestamps are `Instant` (columns are `timestamptz`, JDBC time zone is UTC). No `LocalDateTime`, no `Date`.
- Exceptions are unchecked and carry a message fit for the `ErrorResponse` body: `ResourceNotFoundException` for 404, `AllocationException` for 400.
- Comments say why, not what. Javadoc goes on a type or method whose contract is not obvious from its signature (see `AgentProfileRepository.claimCapacity`).
- Package-private by default. Make a type `public` only when another package needs it; that is also what keeps the module boundaries clean (skill `spring-modulith-modules`).

## Check

```powershell
mvn test
```

A change that touches reflection, serialization or conditional beans is not proven by the JVM tests. Say so in the PR, or run the native build described in `CLAUDE.md`.
