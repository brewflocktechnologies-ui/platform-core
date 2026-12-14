---
name: running-local-stack
description: Use when starting, stopping or debugging platform-core locally, when http://api.platform.localhost returns 502, 503 or 404, when the app fails at startup on a missing DB_URL, DB_PASSWORD or ADMIN_PASSWORD placeholder, or when the app cannot reach Postgres or Traefik.
---

# Running the local stack

One local stack for the whole platform, then the service. A repository never starts its own database or tool.

| # | What | Folder | Start | Ready when |
|---|---|---|---|---|
| 1 | Postgres 18 (`platform-db-local`, db `platform`, migrations and roles), Traefik and the shared services | `E:\AGENTICAI-SUPPORT-PLATFORM\INFRA\platform-infra` | `docker compose up -d` | `docker compose ps` shows healthy |
| 2 | platform-core | this repo | see below | `curl.exe http://api.platform.localhost/actuator/health/readiness` is 200 |

SonarQube and Microcks are in the same file: `docker compose --profile tools up -d`.

## Starting platform-core

Needs `.env` in the repo root (copy `.env.example`, fill `DB_PASSWORD` and `ADMIN_PASSWORD`). `.env` is git-ignored; never print or commit its values.

- **On the host (default for development):** `mvn spring-boot:run -Plocal` from the repo root. It blocks the terminal, so run it in the background or a second terminal. Listens on `PORT` from `.env` (8081). Traefik reaches it through `INFRA\platform-infra\traefik\routes\platform-core.yml`. From an IDE, a jar or the native exe, set `SPRING_PROFILES_ACTIVE=local` instead of `-Plocal` and keep the working directory at the repo root.
- **As a container:** `docker compose up --build` (native image build, several minutes). No port is published; its Traefik labels take priority over the host route while it is up.

Always test through the gateway (`http://api.platform.localhost/...`), not `localhost:8081`, so forwarded headers and routing are exercised. In PowerShell use `curl.exe`; plain `curl` is an alias for `Invoke-WebRequest` in Windows PowerShell.

## Finding out what is wrong

```powershell
docker ps --format "{{.Names}}`t{{.Status}}"                      # which containers are up
curl.exe -s http://traefik.platform.localhost/api/http/routers    # platform-core-host@file and/or platform-core@docker
curl.exe -i http://localhost:8081/actuator/health                 # is the host process itself answering
docker logs platform-core-service --tail 50                       # container mode only
```

## Symptoms

| Symptom | Cause | Fix |
|---|---|---|
| `Could not resolve placeholder 'DB_URL'` (or `DB_PASSWORD`, `ADMIN_PASSWORD`) | `local` profile not active, or `.env` missing, or run from another directory | Use `-Plocal` (or `SPRING_PROFILES_ACTIVE=local`) from the repo root; create `.env` |
| `Set DB_USER in .env` (or `DB_PASSWORD`, `ADMIN_PASSWORD`) from `docker compose` | `.env` missing or incomplete | Create `.env` from `.env.example` |
| 502 or 503 from the gateway | The route exists but nothing healthy is behind it: host app not running, container crash-looping, or `PORT` differs from the URL in `INFRA\platform-infra\traefik\routes\platform-core.yml` | Start the app; keep the two ports equal; read the container logs |
| 404 from the gateway | Traefik has no route: wrong host name, or `INFRA\platform-infra\traefik\routes\platform-core.yml` is missing | Use `api.platform.localhost`; restart the stack |
| Gateway does not answer at all | Stack down, or port 80 taken | Start the stack; set `TRAEFIK_HTTP_PORT` in `INFRA\platform-infra\.env` |
| `network platform-local declared as external, but could not be found` | Stack not started | Start it first |
| `network platform-db_platform-db-net ... could not be found` | Stack not started | Start it first |
| `password authentication failed` or `role "platform_app" does not exist` | Database role missing or `.env` password out of date | See "Database role" below |
| `network platform-observability ... could not be found` (container mode) | Stack started without its observability file | See `docs/observability` in the stack folder |
| `permission denied for table ...` | Grants are per table in platform-db's migrations; local migrations or roles not applied, or the grant does not exist | Run `docker compose up -d` in the stack folder again; a missing grant is a change in platform-db |
| A tool cannot resolve `api.platform.localhost` | Not every resolver maps `*.localhost` | Call `http://127.0.0.1` with header `Host: api.platform.localhost` |

## Database role

The app connects as `platform_app`, not `postgres`. Every `docker compose up -d` in `INFRA\platform-infra` applies pending migrations (`db-migrate`) and then platform-db's `roles.sql` (`db-roles`), which **resets both role passwords** to the values in that folder's `.env`. `PLATFORM_APP_PASSWORD` there must equal `DB_PASSWORD` here. A failure shows in `docker compose logs db-migrate db-roles`.

## Stopping

`Ctrl+C` for the host app; `docker compose --profile tools down` in the stack folder. Stop only what you started. Never add `-v` without the user asking: it deletes the database.
