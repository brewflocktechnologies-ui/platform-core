---
name: test-driving-changes
description: Use when implementing a feature, fixing a bug or refactoring in platform-core, before writing production code, when unsure whether a change needs a unit test, an integration test or both, when a test passes on first run, when a query, lock, row-level-security or tenant change has only Mockito tests, or when tempted to write the tests afterwards.
---

# Test-driving changes in platform-core

Write the failing test, see it fail for the right reason, write the least code that passes, then clean up. Production code written before its test is deleted and redone, not kept "as reference".

## Pick the layer first

A unit test with mocks cannot fail because of SQL, locking, row-level security or HTTP binding. Choose the test that can actually go red for the behaviour you are changing.

| Change | Failing test goes in | Runs with |
|---|---|---|
| Rule in a service or on an entity | Plain JUnit / Mockito, class constructed directly | `mvn test` |
| Status code or body, exception mapping | Controller or MockMvc test | `mvn test` |
| Which paths are open, headers, CSP, CSRF | `SecurityConfigTest` | `mvn test` |
| Query, entity mapping, lock, unique index, tenant isolation, behaviour under concurrency | `*IT` on `PlatformDatabase`: real Postgres 18, platform-db migrations, non-superuser role | `mvn verify` |
| New package or cross-package import | `ModularityTest` | `mvn test` |

`PlatformServiceApplicationTests` runs on H2 with no row-level security. A green run there proves wiring only. No `*IT` test exists yet; the first one starts from `PlatformDatabase`, whose grants are wider than the real per-table ones.

## The loop

```powershell
mvn test "-Dtest=SomeTest#method_condition_outcome"   # red, then green
mvn test                                                                           # nothing else broke
mvn clean verify                                                                   # when a query, mapping or lock changed
```

Quote `-D` arguments in PowerShell.

1. **Red.** One test, named for the behaviour, like its neighbours. Run it. It must fail on the assertion, not on a compile error or a missing stub. A test that passes immediately tests something that already works: change it until it fails.
2. **Green.** The least code that passes. No extra parameter, branch or abstraction the test does not force.
3. **Refactor.** With all tests green. Rename, extract, remove duplication. No new behaviour.

## House style

- `@ExtendWith(MockitoExtension.class)`, `@Mock` fields, AssertJ (`assertThat`, `assertThatThrownBy`). Strict stubs are on: stub only what the case needs.
- Assert on the result and on state. Use `verify` only for an effect that is the point of the test.
- In an `*IT`, seed with `PlatformDatabase.admin()` and act through the application as `platform_app`. The database is shared by the run: each test creates its own rows.
- A bug fix starts with a test that reproduces the bug at the layer where it lives. A race is reproduced against the real database, not simulated with mocks.

## Not finished until

- The new test was seen failing, and the output of the final run was read, not assumed.
- `mvn test` is green; `mvn clean verify` is green if SQL, mapping, locking or tenancy changed. If Docker or the platform-db checkout is missing, the `*IT` tests are skipped, not passed: say so.
- A changed endpoint also has its OpenAPI examples, `.bru` file and native hints updated (skill `adding-api-endpoint`).

## Rationalizations

| Thought | Reality |
|---|---|
| "The unit test with mocks covers the query" | The mock returns what you told it to. Only Postgres runs the SQL. |
| "H2 passed" | H2 has no row-level security and other locking. |
| "I'll add the test after, it is the same" | A test written after passes on first run and proves nothing about the bug. |
| "It is only a refactor" | Then the existing tests must stay green without edits. If a test needs changing, behaviour changed. |
| "The IT is slow" | Only it can catch a mapping or tenancy error. Run it once before finishing. |
