#!/usr/bin/env bash
# The database "platform_e2e" in the platform's one Postgres: dropped and recreated on every call,
# holds only test rows. It does not touch "platform". Run from the platform-core root; needs the LOCAL
# stack up and platform-db's roles bootstrap done (deploy/ops/bootstrap/roles.sql).
set -euo pipefail
container=platform-db-local
db=platform_e2e
migrations="${PLATFORM_DB_MIGRATIONS_DIR:-../../DB/platform-db/db/migrations}/ddl/versioned"

admin() { docker exec -i "$container" psql -q -v ON_ERROR_STOP=1 -U postgres "$@"; }
admin -d postgres -c "DROP DATABASE IF EXISTS $db WITH (FORCE)" -c "CREATE DATABASE $db"
sql() { admin -d "$db" "$@"; }
for file in $(ls "$migrations"/V*.sql | sort -V); do sql < "$file"; done

# The platform_app role and its session limits belong to the server, so only the grants are per database
sql <<SQL
GRANT USAGE ON SCHEMA platform TO platform_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA platform TO platform_app;

INSERT INTO platform.tenant (id, tenant_key, name, status, created_by, updated_by) VALUES
  ('a0000000-0000-4000-8000-000000000001', 'default-org', 'Demo', 'ACTIVE', 'e2e', 'e2e'),
  ('b0000000-0000-4000-8000-000000000001', 'other-org', 'Other', 'ACTIVE', 'e2e', 'e2e');
INSERT INTO platform.chat_channel (id, tenant_id, workspace_id, name, created_by, updated_by) VALUES
  ('c0000000-0000-4000-8000-000000000001', 'a0000000-0000-4000-8000-000000000001', 'd0000000-0000-4000-8000-000000000001', 'web', 'e2e', 'e2e');
INSERT INTO platform.chat_inbox (id, tenant_id, workspace_id, channel_id, name, created_by, updated_by) VALUES
  ('11111111-1111-4111-8111-111111111111', 'a0000000-0000-4000-8000-000000000001', 'd0000000-0000-4000-8000-000000000001', 'c0000000-0000-4000-8000-000000000001', 'support', 'e2e', 'e2e');
INSERT INTO platform.chat_queue (tenant_id, inbox_id, name, created_by, updated_by) VALUES
  ('a0000000-0000-4000-8000-000000000001', '11111111-1111-4111-8111-111111111111', 'default', 'e2e', 'e2e');
INSERT INTO platform.chat_agent_profile (id, tenant_id, user_id, max_active, created_by, updated_by) VALUES
  ('aaaaaaa1-0000-4000-8000-000000000001', 'a0000000-0000-4000-8000-000000000001', gen_random_uuid(), 1, 'e2e', 'e2e'),
  ('aaaaaaa2-0000-4000-8000-000000000002', 'a0000000-0000-4000-8000-000000000001', gen_random_uuid(), 1, 'e2e', 'e2e');
INSERT INTO platform.chat_inbox_agent (tenant_id, inbox_id, agent_id, created_by, updated_by)
  SELECT tenant_id, '11111111-1111-4111-8111-111111111111', id, 'e2e', 'e2e' FROM platform.chat_agent_profile;
SQL
echo "database $db ready on 127.0.0.1:5432"
