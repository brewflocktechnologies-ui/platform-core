# Chat runbook

SQL is for the local stack: `docker exec -it platform-db-local psql -U postgres -d platform`. On a server use the
database administrator; `platform_app` sees nothing without `app.tenant_id`. Metrics (`/actuator/prometheus`):
`chat_offers_total{outcome}`, `chat_outbox_dead_total`, `chat_reconcile_mismatch_total`. A worker failure logs
`<worker> failed` or `<KIND> work of tenant <id> failed`.

## Stuck queue (conversations stay WAITING)

```sql
SELECT tenant_id, inbox_id, count(*), min(queued_at) FROM platform.chat_queue_entry
WHERE status = 'WAITING' GROUP BY 1, 2;

SELECT a.tenant_id, a.user_id, i.inbox_id, i.enabled, a.workforce_status, a.active_count, a.reserved_count,
  a.max_concurrent, a.max_pending_offers,
  EXISTS (SELECT 1 FROM platform.chat_agent_session s WHERE s.tenant_id = a.tenant_id AND s.user_id = a.user_id
    AND s.status = 'CONNECTED' AND s.lease_expires_at > now()) AS live
FROM platform.chat_agent a JOIN platform.chat_agent_inbox i USING (tenant_id, user_id);
```

An offer needs: an enabled member of the inbox, `AVAILABLE`, `live`, `active + reserved < max_concurrent`,
`reserved < max_pending_offers`, still a workspace member with `chat.agent`. The tenant needs `HUMAN_CHAT` and the
flag `capability.human-chat`, and some instance needs `CHAT_WORKERS_ENABLED=true`. If all of that holds, check the
note and mark it due:

```sql
SELECT * FROM platform.chat_pending_work WHERE kind = 'DISPATCH';

INSERT INTO platform.chat_pending_work (tenant_id, kind, due_at) VALUES ('<tenant>', 'DISPATCH', now())
ON CONFLICT (tenant_id, kind) DO UPDATE SET due_at = now();
```

A supervisor can close or transfer the conversation of an agent who is gone; accepted work is not taken back.

## Outbox DEAD

An event is DEAD after 30 failed publishes (NATS reachable but not acknowledging). Clients are unaffected over
REST; only the push is missing.

```sql
SELECT tenant_id, status, count(*), max(attempts), max(last_error_code) FROM platform.chat_outbox
WHERE status <> 'PUBLISHED' GROUP BY 1, 2;
```

Fix the cause first (app log: `could not be declared`, `has subjects`, `not acknowledged`; disk or stream limit).
Then requeue and mark the work due, both in one transaction:

```sql
BEGIN;
UPDATE platform.chat_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now(),
  locked_by = NULL, locked_until = NULL WHERE status = 'DEAD';
INSERT INTO platform.chat_pending_work (tenant_id, kind, due_at)
SELECT DISTINCT tenant_id, 'OUTBOX', now() FROM platform.chat_outbox WHERE status = 'PENDING'
ON CONFLICT (tenant_id, kind) DO UPDATE SET due_at = now();
COMMIT;
```

## Capacity mismatch (`Chat counters of agent ... disagree`)

The application reports and never repairs. Find how it happened first (manual SQL, a defect): keep the log lines.
Then recompute that agent, holding the row lock:

```sql
BEGIN;
SELECT 1 FROM platform.chat_agent WHERE tenant_id = '<tenant>' AND user_id = '<user>' FOR UPDATE;
UPDATE platform.chat_agent a SET active_count = n.active, reserved_count = n.offered, version = a.version + 1
FROM (SELECT count(*) FILTER (WHERE status = 'ACTIVE') AS active,
             count(*) FILTER (WHERE status = 'OFFERED') AS offered
      FROM platform.chat_assignment WHERE tenant_id = '<tenant>' AND agent_user_id = '<user>') n
WHERE a.tenant_id = '<tenant>' AND a.user_id = '<user>';
COMMIT;
```

All invariants, read only: `node dev-tools/verification/chat-recovery.mjs --invariants` (local).

## NATS down

Effect: requests succeed, events wait as PENDING with no attempt spent, no live pushes. Nothing is lost.

1. In `platform-infra`: `docker compose ps nats`, `docker compose logs nats`, `docker compose up -d nats`.
2. The app reconnects by itself and drains the outbox; no restart needed.
3. An authentication error: `NATS_USER` and `NATS_PASSWORD` of the app and the server differ.

The stream `CHAT_EVENTS_V1` is declared again by the app (7 days, 512 MB). If a stream of that name holds other
subjects, the app logs it and publishes nothing: that is someone's data, decide before removing it.

## Centrifugo down

Effect: messages persist; REST is complete; no live pushes. The consumer retries with growing delays and gives a
notification up after 40 deliveries (about 20 minutes; `chat.realtime.dropped`). Disconnects for revoked access are lost, but REST refuses at
once and tokens last 5 minutes.

1. `docker compose ps centrifugo`, `docker compose logs centrifugo`, `docker compose up -d centrifugo`.
2. Clients reconnect and refetch over REST; no action on the app.
3. `503 CHAT_REALTIME_UNAVAILABLE` means not configured, not down: check `CENTRIFUGO_API_URL`, `_API_KEY`,
   `_TOKEN_SECRET` (at least 32 bytes) and `_PUBLIC_URL`.
