# Chat decisions (PRODUCTOPS-17)

## Product and design

| ID | Decision | By |
|---|---|---|
| D-01 | Chat design revision 2.0 on today's database schema; the unified platform design is superseded | owner |
| D-02 | V1 serves anonymous website visitors and signed-in users | owner |
| D-03 | Every chat record is in a workspace; agents are workspace members; capacity is per tenant | owner |
| D-05 | Core slice: inbox queues, text, offers and manual claim, events and realtime | owner |
| D-04 | `lifecycle` OPEN/CLOSED plus `handlingState` | default, reversible |
| D-09 | No reopen; the customer may close; the customer sends while open, an agent only when assigned; 8 KiB body | default, reversible |
| D-08 | Migrations stay as `postgres`; no `SECURITY DEFINER` is used | default, reversible |

## ADR-001: one customer access path, for visitors and signed-in users

- A widget site has a public key `<tenantId>.<UUID v7>` (older keys: `<tenantId>.<256 random bits>`, still valid). It is configuration, not a credential. A session token is a credential and keeps 256 random bits.
- Bootstrap sets `app.tenant_id` from the key's prefix and looks the key up under row-level security: a forged
  prefix finds nothing. No lookup happens without a tenant.
- It issues an opaque session token `<tenantId>.<256 random bits>`; only its SHA-256 is stored. Expiring, revocable.
- A signed-in user sends a Keycloak token at bootstrap; the contact is linked to that platform user. Customers are
  never tenant members.
- A session reaches only its contact's conversations. Widget routes have their own filter chain: no cookies, so no
  CSRF; per-site origin check; rate limits at the gateway.
- Possession of a tenant id grants nothing.

## ADR-002: background work under row-level security

`chat_pending_work(tenant_id, kind, due_at)` holds ids and times only. `platform_app` may read it while no tenant
is set and writes only its own tenant's rows. A worker reads the due tenants, then works tenant by tenant in
ordinary transactions as `platform_app`, outbox publishing included.

Rejected: a publisher role with its own policy (second login and data source, fails `rls.sql`), and
`SECURITY DEFINER` (migrations run as superuser). No role gets `BYPASSRLS` or DELETE.

## Taken while building

- Staff chat routes have their own filter chain, so `/api/**` keeps its CORS and CSRF behaviour.
- A signed-in contact's session is not carried over by rotation: it would renew a sign-in for ever.
- The stream is `CHAT_EVENTS_V1` on `chat.v1.>`; a stream of that name holding other subjects is left alone.
- Anonymous conversations are limited per widget site (`CHAT_ANONYMOUS_LIMIT` per `CHAT_ANONYMOUS_WINDOW`).
- Centrifugo accepts any origin: customer sites are not known to it, and a connection needs a signed token and
  uses no cookie.
- A wrong agent counter is reported (log and metric), never repaired by the application.

## Open

| Item | State |
|---|---|
| Queue-to-offer p95 misses 1 s on a burst: shorter dispatcher tick, or more than one pending offer per agent | owner |
| Retention and erasure: no role may delete, nothing is purged | deferred |
| Setup changes write no tenant audit event | gap |
| Disabling a whole inbox or a widget site does not disconnect live sockets (5 minute token) | accepted for V1 unless the owner says otherwise |
| The AI chat draft in `docs/superpowers` conflicts with this design | later phase |
