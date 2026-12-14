# OpenFGA impact analysis (Gate 0), 2026-12-14

Inventory of every reference in the three repositories before anything was removed (`git grep -i "openfga|fga"`, file listing, `docker volume ls`).

| Repository | What refers to OpenFGA | Effect of removal |
|---|---|---|
| platform-core | **No code, dependency, setting or test.** Only `CLAUDE.md` wording and earlier reports | none on behaviour |
| platform-infra | services `openfga-migrate` and `openfga` (profile `authorization`, off by default), port 8090, `OPENFGA_*` variables, secrets in bootstrap scripts, checks in `verify-local.sh` and `tests/identity.mjs`, `openfga/model.json`, docs | remove; nothing depends on the services at startup |
| platform-db | `deploy/ops/bootstrap/vendor-databases.sql` creates role and database `openfga` | stop creating them |
| Docker volumes | none of its own; its data is the database `openfga` inside `platform-db_postgres_data` | left in place |

No application table, column, policy or grant belongs to OpenFGA. The authorization data is already PostgreSQL: `tenant_membership`, `organization_membership`, `workspace_membership`, `role`, `permission`, `role_permission`. There is no tuple synchronisation or event handler to replace.

**Data safety:** the database `openfga`, the role `openfga` and the `OPENFGA_*` values in a developer's `.env` are not touched. Removing them later is a manual, separately approved step.
