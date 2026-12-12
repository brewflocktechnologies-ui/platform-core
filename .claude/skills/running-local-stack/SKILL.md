---
name: running-local-stack
description: Use when starting, stopping or debugging platform-core locally, when http://api.platform.localhost returns 502, 503 or 404, when the app fails at startup on a missing DB_URL, DB_PASSWORD or ADMIN_PASSWORD placeholder, or when the app cannot reach Postgres or Traefik.
---

# Running the local stack

Three separate stacks, started in this order. Each one is owned by a different folder; never fold one into another.

| # | Stack | Folder | Start | Ready when |
|---|---|---|---|---|
| 1 | Postgres 18 (`platform-db-local`, db `mydb`) | `E:\AGENTICAI-SUPPORT-PLATFORM\DB\platform-db` | `docker compose up -d postgres` | `docker compose ps` shows healthy |
| 2 | Traefik gateway (`platform-traefik`) | `E:\AGENTICAI-SUPPORT-PLATFORM\LOCAL` | `docker compose up -d` | http://traefik.platform.localhost loads |
| 3 | platform-core | this repo | see below | `curl.exe http://api.platform.localhost/actuator/health/readiness` is 200 |

## Starting platform-core

Needs `.env` in the repo root (copy `.env.example`, fill `DB_PASSWORD` and `ADMIN_PASSWORD`). `.env` is git-ignored; never print or commit its values.

- **On the host (default for development):** `mvn spring-boot:run -Plocal` from the repo root. It blocks the terminal, so run it in the background or a second terminal. Listens on `PORT` from `.env` (8081). Traefik reaches it through `deploy/local/traefik/platform-core.yml`. From an IDE, a jar or the native exe, set `SPRING_PROFILES_ACTIVE=local` instead of `-Plocal` and keep the working directory at the repo root.
- **As a container:** `docker compose up --build` (native image build, several minutes). No port is published; its Traefik labels take priority over the host route while it is up.

Always test through the gateway (`http://api.platform.localhost/...`), not `localhost:8081`, so forwarded headers and routing are exercised. In PowerShell use `curl.exe`; plain `curl` is an alias for `Invoke-WebRequest` in Windows PowerShell.

## Finding out what is wrong

```powershell
docker ps --format "{{.Names}}`t{{.Status}}"                      # which of the three stacks are up
curl.exe -s http://traefik.platform.localhost/api/http/routers    # platform-core-host@file and/or platform-core@docker
curl.exe -i http://localhost:8081/actuator/health                 # is the host process itself answering
docker logs platform-core-service --tail 50                       # container mode only
```

## Symptoms

| Symptom | Cause | Fix |
|---|---|---|
| `Could not resolve placeholder 'DB_URL'` (or `DB_PASSWORD`, `ADMIN_PASSWORD`) | `local` profile not active, or `.env` missing, or run from another directory | Use `-Plocal` (or `SPRING_PROFILES_ACTIVE=local`) from the repo root; create `.env` |
| `Set DB_USER in .env` (or `DB_PASSWORD`, `ADMIN_PASSWORD`) from `docker compose` | `.env` missing or incomplete | Create `.env` from `.env.example` |
| 502 or 503 from the gateway | The route exists but nothing healthy is behind it: host app not running, container crash-looping, or `PORT` differs from the URL in `deploy/local/traefik/platform-core.yml` | Start the app; keep the two ports equal; read the container logs |
| 404 from the gateway | Traefik has no route: wrong host name, or the `LOCAL` stack was started before this repo's `deploy/local/traefik` folder existed | Use `api.platform.localhost`; restart the `LOCAL` stack |
| Gateway does not answer at all | `LOCAL` stack down, or port 80 taken | Start `LOCAL`; set `TRAEFIK_HTTP_PORT` in `LOCAL\.env` |
| `network platform-local declared as external, but could not be found` | Gateway stack not started | Start `LOCAL` first |
| `network platform-db_platform-db-net ... could not be found` | Database stack not started | Start `DB\platform-db` first |
| `password authentication failed` or `role "platform_app" does not exist` | Database role missing or `.env` password out of date | See "Database role" below |
| `permission denied for table ...` after a new migration | Local migrations run as `postgres`, so default grants for `platform_app` do not apply | Re-run `roles.sql` (below) |
| `/allocation/*` returns 500 `relation "platform.agents" does not exist` | Known: entities are not yet mapped to the `platform.chat_*` tables | See skill `mapping-entities-to-platform-db` |
| A tool cannot resolve `api.platform.localhost` | Not every resolver maps `*.localhost` | Call `http://127.0.0.1` with header `Host: api.platform.localhost` |

## Database role

The app connects as `platform_app`, not `postgres`. The role is created by platform-db's bootstrap script. Running it changes the database, so ask the user first. It is idempotent, but it **resets both passwords** on every run: pass the current `DB_PASSWORD` from `.env` as `app_password`, and store the migrator password you pass in `LOCAL\.env` as `MIGRATOR_DB_PASSWORD`. Run it in Git Bash (the Bash tool), not PowerShell, because of the input redirect:

```bash
docker exec -i platform-db-local psql -U postgres -d mydb -v ON_ERROR_STOP=1 \
  -v migrator_password="$MIGRATOR_PW" -v app_password="$APP_PW" -f - \
  < /e/AGENTICAI-SUPPORT-PLATFORM/DB/platform-db/deploy/ops/bootstrap/roles.sql
```

## Stopping

`Ctrl+C` for the host app; `docker compose down` in each folder. Stop only what you started. Never run `docker compose down -v` in `DB\platform-db` without the user asking: it deletes the database.
