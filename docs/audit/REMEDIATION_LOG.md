# Remediation log

| # | Severity | Defect and root cause | Change | Evidence |
|---|---|---|---|---|
| D1 | Critical | Vulnerable libraries in the migrator: versions never updated | platform-db: Flyway 13.14.0, pgjdbc 42.7.15 | OSV rescan clean; fresh and existing database pass |
| D2 | Medium | `.env` copied into the Docker build: `!.env` in `.dockerignore` | line removed | by reading; an image or build cache made before this may still hold it |
| D3 | Medium | Stage could not migrate: `stage` not an allowed environment | `MigrationRunner` | migrator accepts `stage` |
| D4 | Low | A wrong working directory reported "up to date" | `failOnMissingLocations` | refused from `/tmp` |
| D5 | Medium | No isolation regression test | `db/tests/rls.sql`, CI step | passes; fails with FORCE removed; **CI itself not yet run** |
| D6 | Low | Health check answered before the database accepted TCP | `pg_isready -h 127.0.0.1` | stack starts |
| D7 | Low | Identity test could hang, and failed on the gateway's 404 right after a recreate | timeout and 404 retry in `tests/identity.mjs` | 3 of 3 persistence runs pass |
| D8 | Medium | Bruno gateway environment unusable from the command line on Windows (`*.localhost` not resolved); claim checks used an unsupported encoding | `Host` header script, plain base64 | Bruno results |
| D9 | - | A published port stayed unanswered under Rancher Desktop | none: not reproduced on Docker Desktop (16 recreations) | - |
| - | Decision | OpenFGA off until authorization is built | `authorization` profile | compose validation |
| R1 | Medium | The new isolation test accepted an open policy (found by the review of the fixes) | every policy must name `app.tenant_id`; an own-tenant write precedes the refusals; read-only tables checked | passes; fails with `USING (true)` on `subscription` |
| R2 | Low | Stale profile docs, duplicate `.dockerignore` line, Bruno note on the realm case | edited | compose validation |
