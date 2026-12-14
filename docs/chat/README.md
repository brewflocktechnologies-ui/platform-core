# Running chat locally

Design: [`CHAT_IMPLEMENTATION_PLAN.md`](CHAT_IMPLEMENTATION_PLAN.md). Verification and review: [`CHAT_E2E_REPORT.md`](CHAT_E2E_REPORT.md). API: [`openapi.json`](../../openapi.json).

## Start

1. In `INFRA\platform-infra\.env` set the role passwords, `CENTRIFUGO_API_KEY` and `CENTRIFUGO_TOKEN_SECRET` (see `.env.example` there).
2. `docker compose up -d` in that folder. This starts Postgres with its migrations and roles, Traefik, NATS JetStream and Centrifugo.
3. In this repository's `.env` set the chat lines from `.env.example`, with the same key and secret.
4. `mvn spring-boot:run -Plocal`

Chat needs, per tenant: a channel, an inbox on that channel, an enabled queue for the inbox, and agent profiles that are members of the inbox. platform-db does not seed these yet.

| Page | URL |
|---|---|
| Customer | `http://api.platform.localhost/simulator/client.html?inbox=<inbox id>` |
| Agent | `http://api.platform.localhost/simulator/agent.html?agent=<agent id>` |

Each browser tab is its own customer or agent. The pages exist only while `CHAT_SIMULATOR_DIR` is set, and agent calls work only while `CHAT_LOCAL_IDENTITIES=true`.

## Demonstration with its own data

This uses the database `platform_e2e` in `platform-db-local`, recreated by the setup script; `platform` is left untouched. Run from the repository root in Git Bash, with step 2 above done:

```bash
bash dev-tools/e2e/setup-db.sh
mvn -q package -DskipTests
DB_URL='jdbc:postgresql://localhost:5432/platform_e2e?socketTimeout=90' java -jar target/platform-core-service-0.0.1-SNAPSHOT.jar
```

and in a second shell:

```bash
node dev-tools/e2e/chat-e2e.mjs
# contract test of every operation (needs a fresh database and Microcks)
(cd ../../INFRA/platform-infra && docker compose --profile tools up -d microcks)
bash dev-tools/e2e/setup-db.sh && node dev-tools/e2e/chat-contract.mjs
```

The script restarts `platform-centrifugo` and `platform-nats` on purpose. It assumes a fresh database, so run `setup-db.sh` again before repeating it.

## When something is wrong

| Symptom | Check |
|---|---|
| Messages save but nothing updates live | `NATS_URL` set? Log line "NATS is not available"? Rows in `chat_outbox_event` with `published_at` null |
| Browser shows "reconnecting" | `platform-infra` stack healthy; `CENTRIFUGO_TOKEN_SECRET` equal on both sides; page opened on an allowed origin (`INFRA\platform-infra\centrifugo\config.json`) |
| Agent page answers 403 | `CHAT_LOCAL_IDENTITIES=true` |
| Conversation stays queued | Agent `ONLINE`, below `max_active`, member of the inbox; queue strategy not `MANUAL` |
| Starting a conversation answers 400 | The inbox has no enabled queue |
