---
name: mapping-entities-to-platform-db
description: Use when adding or changing a JPA entity, repository or query in platform-core, when a table or column is missing ("relation does not exist"), when a schema change seems needed, or when a query returns no rows for the platform_app user.
---

# Mapping entities to the platform-db schema

**The database schema is owned by `E:\AGENTICAI-SUPPORT-PLATFORM\DB\platform-db` (Flyway). This service only maps onto it.** Read the DDL there (`db/migrations/ddl/versioned/V<n>.1__<table>_ddl.sql`) before writing an entity; do not guess columns.

## Rules

1. **No DDL from this repo.** `spring.jpa.hibernate.ddl-auto` stays `none`. No Flyway/Liquibase here, no loose `.sql` files, no `@Table(indexes=...)` expecting to be created.
2. **Schema is `platform`**, set once through `hibernate.default_schema`. Do not repeat `schema = "platform"` on entities.
3. **Ids are `uuid`.** `@Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;`. No sequences.
4. **Not every table has `tenant_id`.** `tenant`, `platform_user`, `external_identity` and the reference tables are global. On a tenant-owned table, map `tenantId` and include it in every repository query.
5. **Row-level security is forced on tenant-owned tables**, keyed on `app.tenant_id`. `platform_app` sees zero rows and every insert fails until the same transaction runs
   `SELECT set_config('app.tenant_id', :tenantId, true)`.
   The third argument `true` makes it transaction-local, which is what keeps it safe with a connection pool. A repository call outside a transaction never sees it.
6. **Grants are per table** (`*_grant.sql`): `platform_app` is a member of `platform_app_rw` and may have only `SELECT`, or no `DELETE`. Entities for read-only tables are `@Immutable`.
7. **Timestamps are `timestamptz`**: map to `Instant`, never `LocalDateTime`. Hibernate's JDBC time zone is UTC.
8. **Set the audit column `updated_by`** on writes. Not every table has `updated_at`.
9. **Status columns are `text` with `CHECK` constraints.** Use `@Enumerated(EnumType.STRING)` with constants identical to the allowed values.
10. **Optimistic locking:** where a table has a `version` column, map it with `@Version`.

## When to stop and ask the user

A table, column, index or grant is missing. That is a change in platform-db, made there with its `flyway-migration` skill from a ticket in Plane (the team's issue tracker). Do not work around it here.

## Checking a mapping

- Run once with the environment variable `SPRING_JPA_HIBERNATE_DDL_AUTO=validate` (not a committed change): startup fails on any table or column mismatch.
- Inspect the real table: `docker exec platform-db-local psql -U postgres -d platform -c "\d platform.platform_user"`.
- Add an `*IT` case on `PlatformDatabase` for a new entity or query (skill `test-driving-changes`). The H2 context test cannot prove a Postgres mapping. `PlatformDatabase` grants every table, so it does not prove the grants.
