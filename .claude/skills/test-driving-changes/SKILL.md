---
name: test-driving-changes
description: Use when implementing a feature, fixing a bug or refactoring in platform-core, before writing production code, when unsure whether a change needs a unit test, AllocationIT or both, when a test passes on first run, when a query, lock, row-level-security or tenant change has only Mockito tests, or when tempted to write the tests afterwards.
---

# Test-driving changes in platform-core

Write the failing test, see it fail for the right reason, write the least code that passes, then clean up. Production code written before its test is deleted and redone, not kept "as reference".

## Pick the layer first

The unit tests mock the repositories, so they cannot fail because of SQL, locking, row-level security or HTTP binding. Choose the test that can actually go red for the behaviour you are changing.

| Change | Failing test goes in | Runs with |
|---|---|---|
| Rule in a service (who may be assigned, limits, ordering of calls) | `AgentAssignmentServiceTest`, `AllocationServiceTest`: Mockito, class constructed directly | `mvn test` |
| State rule on an entity | `ChatConversationTest`: plain JUnit, no mocks | `mvn test` |
| Status code or body for an input, exception mapping | `AllocationControllerTest` | `mvn test` |
| Which paths are open, headers, CSP | `SecurityConfigTest` | `mvn test` |
| JPQL or native query, entity mapping, lock, unique index, tenant isolation, anything with `set_config` | `AllocationIT`: real Postgres 18, platform-db migrations, non-superuser role | `mvn verify` |
| Behaviour under concurrency | `AllocationIT`, with real threads against the real database | `mvn verify` |
| Header or parameter binding over real HTTP | `AllocationIT` (`RANDOM_PORT` + `HttpClient`) | `mvn verify` |
| New package or cross-package import | `ModularityTest` | `mvn test` |

`PlatformServiceApplicationTests` runs on H2 with no row-level security. A green run there proves wiring only.

## The loop

```powershell
mvn test "-Dtest=AllocationServiceTest#bulkAssign_emptyQueue_doesNotLookAtAgents"   # red, then green
mvn test                                                                           # nothing else broke
mvn clean verify                                                                   # when a query, mapping or lock changed
```

Quote `-D` arguments in PowerShell.

1. **Red.** One test, named `method_condition_outcome` like its neighbours. Run it. It must fail on the assertion, not on a compile error or a missing stub. A test that passes immediately tests something that already works: change it until it fails.
2. **Green.** The least code that passes. No extra parameter, branch or abstraction the test does not force.
3. **Refactor.** With all tests green. Rename, extract, remove duplication. No new behaviour.

## House style

- `@ExtendWith(MockitoExtension.class)`, `@Mock` fields, AssertJ (`assertThat`, `assertThatThrownBy`). Strict stubs are on: an unused `when(...)` fails the test, so stub only what the case needs.
- Constants `TENANT`, `INBOX`, `AGENT` as random `UUID`s at the top of the class; small factory methods such as `agent(id, active, max)` instead of builders.
- Assert on the result and on state. Use `verify` only for an effect that is the point of the test (capacity claimed, event published, `tenantSession.apply` called first).
- In `AllocationIT`, seed rows with the superuser `JdbcTemplate` helpers (`inbox()`, `agent(...)`, `conversation(...)`) and act through the application as `platform_app`. Each test creates its own tenant-scoped rows; do not depend on another test's data.
- A bug fix starts with a test that reproduces the bug at the layer where it lives. A race is reproduced in `AllocationIT`, not simulated with mocks.

## Not finished until

- The new test was seen failing, and the output of the final run was read, not assumed.
- `mvn test` is green; `mvn clean verify` is green if SQL, mapping, locking or tenancy changed. If Docker or the platform-db checkout is missing, `AllocationIT` is skipped, not passed: say so.
- A changed endpoint also has its OpenAPI examples, `.bru` file and native hints updated (skill `adding-api-endpoint`).

## Rationalizations

| Thought | Reality |
|---|---|
| "The unit test with mocks covers the query" | The mock returns what you told it to. Only Postgres runs the SQL. |
| "H2 passed" | H2 has no row-level security and other locking. |
| "I'll add the test after, it is the same" | A test written after passes on first run and proves nothing about the bug. |
| "It is only a refactor" | Then the existing tests must stay green without edits. If a test needs changing, behaviour changed. |
| "AllocationIT is slow" | It is the only test that has ever caught a mapping or tenancy error here. Run it once before finishing. |
