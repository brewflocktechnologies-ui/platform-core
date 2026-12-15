# Chat

Human chat between a website's visitors (anonymous or signed in) and the agents of a workspace. V1: inbox queues,
plain text, automatic offers and manual claim, transfer between inboxes, close, live updates. Not in V1: teams,
skills, priority, attachments, internal notes, reopen, supervisor forced assignment, retention and erasure.

| Document | What |
|---|---|
| `API.md` | routes, errors, realtime, events |
| `DECISIONS.md` | decisions and ADRs |
| `DEFINITION_OF_DONE.md` | gate and verdict |
| `TEST_REPORT.md` | results, the missed target, what was not verified |
| `RUNBOOK.md` | what to do when it misbehaves |

## Architecture

```
browser --REST--> Traefik --> platform-core (module chat) --> PostgreSQL (RLS)
browser <--WebSocket-- Traefik <-- Centrifugo <-- realtime consumer <-- NATS JetStream <-- outbox relay
```

- One Spring Modulith module, `chat`; nothing depends on it. Tables are `platform.chat_*`, owned by `platform-db`.
- A state change and its event are one transaction (`chat_outbox`). Events carry ids only, never text.
- Five workers on virtual threads in every instance: dispatcher (500 ms), offer expiry (1 s), presence (5 s),
  outbox relay (500 ms), realtime (100 ms). They find work in `chat_pending_work`, keep nothing in memory and are
  kept apart by row locks. `CHAT_WORKERS_ENABLED=false` turns them off.
- REST is the truth; a push only says "fetch". NATS and Centrifugo are not needed to start or to accept messages.
- Customers have their own filter chain: no cookie, no CSRF, an origin list per widget site.
- Gates: entitlement `HUMAN_CHAT`, rollout flag `capability.human-chat`, permissions `chat.configure`,
  `chat.agent`, `chat.supervise`.

## Try it locally

Docker Desktop and Node.js. PowerShell unless it says Git Bash.

1. In `INFRA\platform-infra`, Git Bash: `bash scripts/bootstrap.sh --with-core` (adds only what is missing, the
   chat settings included), then `bash scripts/up-local.sh identity`.
2. Same folder: `docker compose --profile chat-sim up -d`.
3. In `BE\platform-core`: `docker compose up --build -d` (several minutes the first time). Ready when
   `http://api.platform.localhost/actuator/health/readiness` answers 200.
4. In `platform-infra`: `node tests/chat-setup.mjs`. It creates a demo tenant through the API (safe to repeat),
   prints the tenant id, workspace id and widget key and keeps them in `tests/chat-setup.local.json`.
5. Agent: `node tests/chat-setup.mjs token agent01 | Set-Clipboard`. Open
   <http://chat-sim.platform.localhost/agent.html>, paste the token, tenant id and workspace id, press Connect.
   The badge must read `live`; set the status to AVAILABLE.
6. Customer: open <http://chat-sim.platform.localhost/customer.html> in another window, paste the widget key,
   enter a name, tick "keep this chat session", press Start session, write a first message.
7. Agent: press Accept within 30 s. Write both ways; messages appear without reloading.
8. Catch-up: customer presses "Disconnect live", agent writes, customer presses "Reconnect live".
9. Manual claim: start another conversation, press Decline, then Claim in the queue (within 5 s, before it is
   offered again).
10. Expiry: leave an offer for 30 s; it disappears and comes back later.
11. Transfer: pick the other inbox under "Transfer to", press Transfer, accept the new offer.
12. Close from either side; the other follows.
13. Supervisor: a second agent window with `token admin` sees all open conversations and can close any.
14. Signed-in customer: paste the output of `token customer01` into "Keycloak token" before Start session.

A token lasts 15 minutes; paste a new one when it expires. If a changed file in `traefik/routes` is not picked
up (seen on Windows), run `docker compose restart traefik`.

Tests: `mvn clean verify` (Docker up, `platform-db` checked out beside this repository). Load:
`node tests/chat-load/chat-load.mjs` in `platform-infra`. Bruno: `BRUNO/Chat`, environment "Local Gateway".
