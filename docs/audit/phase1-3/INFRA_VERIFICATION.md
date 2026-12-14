# Infrastructure verification (Phase 1)

Final runs on Docker Desktop.

| Check | Command | Result |
|---|---|---|
| Compose, local and stage | `tests/compose-config.sh` | PASS 8/8 |
| Start with cache, identity, storage | `scripts/up-local.sh --all` | PASS |
| Health, logins, Valkey, S3, Keycloak token and signature, persistence after recreating containers | `scripts/verify-local.sh --persistence` | PASS 37/37 in three consecutive runs after the test fix (D7); 1 skipped: OpenFGA off |
| Internal services through the gateway (11 host names, unknown host) | requests to port 80 | PASS, all 404 |
| Actuator through the gateway | `/actuator/prometheus`, `/env` | PASS, 401 |
| Published ports | `docker ps` | PASS, all on 127.0.0.1: 80, 4222, 5432, 6379, 8000, 8180, 8333 |
| Privileged containers | `docker inspect` | none; local Traefik mounts the Docker socket (L4) |
| Limits and restart policy | `docker inspect` | memory limit and `unless-stopped` on every service |
| Valkey settings | `valkey.conf` (read) | AOF everysec, 192 MB, volatile-lru, protected mode |
| Wrong database password | `psql` | PASS, refused |
| Database connection limits | `pg_roles` | none set per role; server 100 (L6) |

**Not tested:** OpenFGA (off by decision: health, persistence, model checks), Stage deployment and TLS, the stage `/realms/master` exclusion against encoded paths, Keycloak or database restore from backup.
