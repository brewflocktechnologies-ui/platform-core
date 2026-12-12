---
name: fifteen-factor-review
description: Use when reviewing a change to platform-core before commit or PR, when touching application.properties, .env.example, Dockerfile, docker-compose.yml, pom.xml profiles or deploy/, when adding a setting, credential, port, file path, cache, scheduled job or background state, or when asked whether the service follows 12-factor or 15-factor practice.
---

# Fifteen-factor review

Review the change, not the repo. Get it with `git status --short` and `git diff HEAD`; read untracked files in full, since `git diff` does not show them. Check each changed line against the table. Report only violations the change introduces.

| # | Factor | In this repo, a violation looks like |
|---|---|---|
| 1 | One codebase | Environment-specific branches or copies; another service's files (gateway, database DDL) added here |
| 2 | API first | Endpoint without OpenAPI annotations and examples; `openapi.json` not refreshed |
| 3 | Dependencies | Version not pinned; tool assumed on the machine; unused dependency added |
| 4 | Design, build, release, run | Config baked into the image; Dockerfile reads `.env`; building differently per environment |
| 5 | Configuration and credentials | In `application*.properties` or Java: any literal host, URL, password or token, or a default for a credential (`${DB_PASSWORD:postgres}`). Must be `${ENV_VAR}`; secrets have **no** default. A real secret anywhere, including compose, docs and `.env.example`. A new variable missing from `.env.example`. A property key defined twice |
| 6 | Logs | Writing to a file, a custom appender, or `System.out` instead of the logger to stdout |
| 7 | Disposability | Slow startup work, non-graceful shutdown, work lost on SIGTERM |
| 8 | Backing services | Postgres or any service reached by anything other than a URL from the environment; a database container defined in this repo |
| 9 | Environment parity | Behaviour switched on profile name in Java (`@Profile`, `if local`); a different database engine outside tests |
| 10 | Administrative processes | Schema changes or data fixes run from the app or from SQL files here; they belong in `DB/platform-db` |
| 11 | Port binding | Hard-coded `server.port`; publishing the app port in compose instead of going through Traefik |
| 12 | Stateless processes | New `static` or singleton maps, counters, caches or sessions holding request state |
| 13 | Concurrency | `synchronized` around I/O on virtual threads; a non-thread-safe collection (`HashMap`, `ArrayList`) shared between requests; assuming a single instance |
| 14 | Telemetry | New endpoint or dependency without health, metric or trace coverage; exposing more actuator endpoints publicly |
| 15 | Authentication and authorization | New path that is `permitAll` without a stated reason; tenant not checked |

## Not violations

These are local-development wiring, deliberately literal:

- `docker-compose.yml`, `docker-compose.microcks.yml` and `deploy/local/`: container names, local host names, `PORT: "8080"`, `${DB_NAME:-mydb}`.
- `.env.example`: non-secret local values (URL, user name, port). Secret values stay empty.
- Non-secret defaults in `application.properties`: `${PORT:8080}`, `${DB_SCHEMA:platform}`, `${ADMIN_USERNAME:admin}`.

## Known gaps (do not report as new; do not make worse)

- **15:** `/allocation/**` is `permitAll`, and the tenant comes from the unauthenticated `X-Tenant-Key` header. Safe only behind a trusted gateway.
- **9:** the context test uses H2; only `AllocationIT` runs on Postgres.
- **14:** only `health` and `info`; no metrics or tracing export.
- **6:** logs are plain text, not structured JSON.
- **3:** `sonarqube:community` and `microcks-uber:latest` are unpinned tool images; `pom.xml` carries unused Kotlin, Lombok and Testcontainers entries.
- `app.docs.enabled` is resolved at build time in the native image.

## Output

1. Violations introduced by the change: factor, `file:line`, what to do instead.
2. Known gaps the change touches or widens.
3. One line: pass, or the count of violations.

If nothing is wrong, say so in one line. Do not pad the report with factors that pass.
