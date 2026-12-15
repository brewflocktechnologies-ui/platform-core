# Chat V1 test report

2026-12-15, local platform, native image behind Traefik. Revisions (branch `story/PRODUCTOPS-17`):
`platform-db` 3f65025, `platform-core` 3aea456, `platform-infra` 23c3054. The image was built before the last
commit; no source file changed after the build.

## Run at the final gate

| Check | Result |
|---|---|
| `mvn clean verify` | 50 unit, 123 integration; 0 failures, 0 errors, 0 skipped |
| `db/tests/rls.sql`, `db/tests/chat_rls.sql` on the local database | both exit 0 |
| `probe.mjs` + `contract-check.mjs` | 516 hostile requests to 81 operations, 0 server errors, 0 deviations |
| Bruno `Chat` | 86/86 requests, 144/144 assertions |
| Bruno `Health and docs`, `Tenancy`, `Organization`, `Features` | 5/5, 25/25, 41/41, 27/27 requests, no failed assertion |
| `contract-check.mjs` over those Bruno reports | 167 calls, 0 deviations |
| `chat-recovery.mjs --invariants` | all 8 passed (269 conversations, 837 messages, 121 assignments) |
| `tests/compose-config.sh` | 26/26 |
| `scripts/verify-local.sh` | all passed, NATS without password refused |
| `tests/chat-setup.mjs` twice | same ids, exit 0 both times |
| Gateway, container routes | 17 KB body: 413; 120 parallel bootstraps: 50 answered 429 |
| `<img src=x onerror=alert(1)>` on the customer page | shown as text, no `img` element, no alert |
| Logs of app, gateway, Centrifugo, NATS | 0 tokens, 0 session tokens, 0 matches for test message text |

## Taken from the end-to-end run of the same day (not repeated)

| Check | Result |
|---|---|
| Bruno `Identity`, `Identity blocked` | 12/12, 2/2 |
| `reliability.mjs` | all passed |
| `chat-recovery.mjs` | all passed; after recovery: NATS outbox drained 0.2 s, Centrifugo socket back 3.6 s, app restart 9.5 s, database 1.9 s |
| Browser, scripted with Playwright (anonymous, signed-in, agent, supervisor) | 47/47; 7 screenshots and the log are in a temporary folder, not kept in a repository |
| Flood cap | 110 anonymous conversations in under a minute: 100 created, 10 `CHAT_SITE_BUSY` |

## Load: 50 visitors, 10 agents (capacity 3), 60 sockets, three runs

| | Run 1 | Run 2 | Run 3 | Target |
|---|---|---|---|---|
| Handled / waiting | 30 / 20 | 30 / 20 | 30 / 20 | 30 / 20 |
| Capacity violations, duplicates, lost | 0 | 0 | 0 | 0 |
| Send p95 (n=180) | 32 ms | 32 ms | 36 ms | < 300 ms |
| Queue to offer p95 (n=30) | **1270 ms** | **1562 ms** | **1177 ms** | < 1000 ms, **missed** |

Cause: an agent holds one unanswered offer at a time and the dispatcher ticks every 500 ms, so 30 simultaneous
arrivals to 10 agents go out in three rounds. A single arrival with a free agent is offered within one tick. One
developer machine; says nothing about a server.

## Defects of the end-to-end run

D1 High (quadratic body validation), D2 to D9 Medium and Low: all fixed, each with a regression check.

## Not verified

- 429 and 413 on the host-run routes (`mvn spring-boot:run`): configuration checked, never exercised.
- Stage compose files: parsed only. No stage deployment, backups or high availability.
- CI: no pull request, no `PLATFORM_DB_TOKEN` run. It checks out `platform-db` `dev`, so it cannot pass before
  the chat migrations are there.
- Coverage and SonarQube. Microcks.
- Independent security and architecture review of the final diff: no report exists.
- Soak, several instances through the gateway, multi-node Centrifugo.
- Realtime with a live client of a second tenant (channels are tenant-scoped; isolation is tested over REST and
  with a second client of the same tenant).
