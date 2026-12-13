# Chat verification and review report (PRODUCTOPS-3)

Run on 2026-12-13, Windows 11, Java 25, Docker. **This is a verified local prototype, not production-ready**: see "Not done".

## Tests executed

| Command | Result |
|---|---|
| `mvn clean verify` | 123 unit tests and 22 integration tests passed |
| SonarQube (local) | Quality gate passed; 99.3% coverage; 0 bugs, code smells, vulnerabilities and hotspots |
| CSRF | Every write needs a token on every filter chain, with no exemption |
| `node dev-tools/e2e/chat-e2e.mjs` (through Traefik, real NATS and Centrifugo) | 21 checks passed |
| `node dev-tools/e2e/chat-contract.mjs` (Microcks, every operation) | 20 of 20 operations match the OpenAPI schema |
| BootUI advisors (`-Plocal`, test database with platform-db's settings) | 100 in all nine scored areas, nothing dismissed; 43 info notes remain |
| Built-in browser, `client.html` and `agent.html` | start, queue, automatic allocation, messages both ways, internal note hidden, history after reload, reconnect, agent offline, resolve, capacity release; no console errors |

The export of `openapi.json` and a last `mvn verify` followed a small change to how the tenant header is documented.

| Required test area | Where |
|---|---|
| Module verification | `ModularityTest` |
| PostgreSQL, tenant isolation, row-level security | `ChatIT`, `AllocationIT` (non-superuser role) |
| NATS and Centrifugo integration, outages | `ChatIT` (containers, paused and resumed), end-to-end script (stopped and started) |
| Message idempotency and ordering | `ChatIT`: retry returns the same row; 20 concurrent sends give sequences 1 to 21 |
| Routing concurrency | `ChatIT`: 8 concurrent sweeps over 12 conversations never exceed capacity 6 |

Test-first was followed for the allocation changes, security paths and every review fix. `ChatIT`'s first eight scenarios were written after the code they test.

## Demonstration (Stage 9)

Two customers queued with no agent online; two agents going online got one each; messages went both ways over WebSocket; an internal note never reached the customer; history was complete after a fresh read; a third conversation waited while both agents were full and was assigned after a resolve; messages sent while Centrifugo and then NATS were stopped were accepted and delivered afterwards; another tenant and another customer were refused.

## Independent review (Stage 8)

A separate review agent read the code without the author's notes. No Critical finding and no cross-tenant leak.

| Finding | Severity | Outcome |
|---|---|---|
| Unassigned conversation left out of the queue | High | Fixed, test added |
| A backlog in one inbox starved the tenant's other inboxes | High | Fixed, test added |
| Visitor responses and events exposed agent ids | High | Fixed, test added |
| Inbox without a queue accepted invisible conversations | Medium | Fixed, test added |
| One failing conversation stopped the routing sweep | Medium | Fixed |
| Lost NATS stream never redeclared | Medium | Fixed; no test wipes a stream |
| Slow NATS delayed routing | Medium | Fixed (relay on its own thread) |
| Container deployment lacked chat settings | Medium | Fixed in `docker-compose.yml`; the container was not built |
| Outages nearly invisible | Medium | Partly: log on NATS loss and return. No outbox-age metric |
| No index on `chat_visitor_session.token_hash` | Medium | **Open, needs platform-db** (below) |
| Token checked after the row lock; unbounded queue view; `/allocation` queue numbers ignored queued chats; simulator transcript mixing and long histories | Low | Fixed |
| Notification dropped after 50 deliveries (about 21 minutes); starting a conversation is not idempotent; agent retry after resolve gets 403; outbox and checkpoints never purged | Low | Open |

## Open items

1. **Migration wanted in platform-db** (new file, after `V27.1`):
   ```sql
   CREATE UNIQUE INDEX ix_chat_visitor_session_token ON platform.chat_visitor_session(tenant_id, token_hash);
   ```
2. **`/allocation/**` is unauthenticated** (existed before). Public visitor traffic now uses the same host, so block it at the gateway or authenticate it before any non-local deployment.
3. Visitors can tell that internal notes exist from gaps in `sequenceNo`.
4. platform-db has no seed for channels, inboxes, queues or agents.

## Not done

- Authentication and authorisation (deferred by the ticket): tenant header, agent header, no rate limit or origin check on conversation start.
- CSRF token handling in the Bruno collection and the k6 script: changed, not run.
- Native image build with the NATS client (`jnats` 2.27.0); the container image.
- Load test (100 requests per second), metrics for outbox backlog, assignment latency and connections.
- Transfer, reopen, typing, presence, attachments, read receipts.
- Automated browser tests: the browser run was driven by hand; the repeatable end-to-end test is the Node script.

## Ticket items that differ from what was built

- `platform-infra` holds the stack but has no remote yet.
- No database migration was needed to build the features.
- Specialised agents: one independent reviewer was used; the other roles were done in sequence by one agent.
