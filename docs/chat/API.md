# Chat V1 API

The V1 contract, corrected to what was built. Operations and schemas: `../openapi.yaml` (`TenancyIT` keeps the
served operations equal to it). Where the two differ on a field, `openapi.yaml` wins.

## 1. Conventions

- Base `/api/v1/chat`. JSON, camelCase (events too). UUIDs as strings. Timestamps RFC 3339 UTC.
- Unknown request fields are ignored. Optional response fields that have no value are `null`.
- Lists answer `{"items":[...]}`. `limit` 1..100, default 50.
- Errors are RFC 9457 `application/problem+json` with an extra string property `code` for chat refusals.
  Framework errors (bean validation 400, filter-chain 401/403, gateway 413/429) have no `code`. The gateway's
  429 and 413 are plain text, not problem details.
- Request size at the gateway: 16 KiB on `/widget/**`, 64 KiB on the rest of the API. Rate per source address:
  bootstrap 5/s (burst 60), other widget routes 50/s (burst 100).
- A resource of another tenant, workspace or contact is `404 CHAT_NOT_FOUND`, never 403.
- There is no `Idempotency-Key` header in chat. Each command states its own idempotency rule.

### 1.1 Three callers

| Caller | Paths | Headers | CSRF | CORS |
|---|---|---|---|---|
| Customer (visitor or signed-in) | `/widget/**` | `Origin` (required), `X-Chat-Session` (all but bootstrap), `Authorization: Bearer <Keycloak>` (bootstrap only, optional) | none: no cookie is read or set | any origin, no credentials; the site's origin list is enforced in the application |
| Agent / supervisor | `/agents/me/**`, `/workspaces/**` | `Authorization: Bearer <Keycloak, aud=platform-core>`, `X-Tenant-ID` | exempt (bearer), as today | origins in `CHAT_STAFF_ORIGINS` |
| Admin setup | `/workspaces/{ws}/inboxes,widget-sites,agents` | as staff | exempt | as staff |

CORS preflight: methods `GET,POST,PUT,PATCH,DELETE,OPTIONS`; request headers `Authorization, Content-Type,
X-Chat-Session, X-Tenant-ID`; max age 600 s; `Access-Control-Allow-Credentials` never sent.

Customer checks, on every `/widget/**` request, in this order: session known, unexpired, unrevoked (else
`401 CHAT_SESSION_INVALID`); site enabled, inbox ACTIVE, workspace open, tenant ACTIVE
(else `404 CHAT_WIDGET_NOT_AVAILABLE`); `HUMAN_CHAT` entitled and rolled out (else `403 CHAT_NOT_ENABLED`);
`Origin` exactly equals one of the site's `allowedOrigins` (else `403 CHAT_ORIGIN_NOT_ALLOWED`). Non-browser
clients send `Origin` themselves.

Staff checks: active tenant member; `HUMAN_CHAT` entitled and rolled out; permission on the path's workspace:

| Need | Permission | Held by |
|---|---|---|
| configure | `chat.configure` on the workspace (tenant roles reach it) | TENANT_OWNER, TENANT_ADMIN, WORKSPACE_ADMIN |
| agent | `chat.agent` by explicit workspace membership | WORKSPACE_ADMIN, WORKSPACE_MEMBER |
| supervise | `chat.supervise` by explicit workspace membership | WORKSPACE_ADMIN |

A missing permission is `403 CHAT_FORBIDDEN`; an unknown workspace is 404. A caller who is no member of the tenant
gets the platform's own 403 without `code`. With `CHAT_STAFF_ORIGINS` blank, a cross-origin call to a staff route
is 403.

### 1.2 Error codes (stable)

| Status | Code | When |
|---|---|---|
| 401 | `CHAT_SESSION_INVALID` | missing, malformed, unknown, expired or revoked `X-Chat-Session` |
| 401 | `CHAT_SIGN_IN_REQUIRED` | bootstrap without a Keycloak token on a site with `allowAnonymous=false` |
| 403 | `CHAT_FORBIDDEN` | permission missing |
| 403 | `CHAT_NOT_ENABLED` | entitlement or rollout off |
| 403 | `CHAT_ORIGIN_NOT_ALLOWED` | see above |
| 403 | `CHAT_NOT_ASSIGNED` | agent sends, transfers or closes without the ACTIVE assignment (and is no supervisor) |
| 404 | `CHAT_NOT_FOUND` | resource unknown or hidden; caller not enrolled as agent on `/agents/me` |
| 404 | `CHAT_WIDGET_NOT_AVAILABLE` | unknown widget key, or site/inbox/workspace/tenant not usable |
| 409 | `CHAT_IDEMPOTENCY_CONFLICT` | same `clientMessageId`, different body |
| 409 | `CHAT_CONVERSATION_CLOSED` | command not allowed on a closed conversation |
| 409 | `CHAT_TOO_MANY_OPEN_CONVERSATIONS` | contact already has 5 open |
| 409 | `CHAT_OFFER_EXPIRED` | accept or decline after `offerExpiresAt` |
| 409 | `CHAT_ASSIGNMENT_STATE_CONFLICT` | assignment no longer OFFERED (and not the idempotent case) |
| 409 | `CHAT_QUEUE_ENTRY_NOT_WAITING` | claim of an entry that is not WAITING |
| 409 | `CHAT_CAPACITY_UNAVAILABLE` | claim with no free slot |
| 409 | `CHAT_AGENT_NOT_ELIGIBLE` | claim or accept while not AVAILABLE (claim), without a live session, or not in the inbox |
| 409 | `CHAT_INBOX_CODE_TAKEN` | inbox code exists with another name |
| 409 | `CHAT_BUSY` | state kept changing under the command: retry |
| 413 | `CHAT_MESSAGE_TOO_LARGE` | body over 8192 UTF-8 bytes |
| 429 | `CHAT_SITE_BUSY` | anonymous visitors of one widget site opened `CHAT_ANONYMOUS_LIMIT` conversations within `CHAT_ANONYMOUS_WINDOW` |
| 422 | `CHAT_CURSOR_OUT_OF_RANGE` | `lastReadSeq` above `lastMessageSeq` |
| 422 | `CHAT_INBOX_NOT_AVAILABLE` | referenced inbox unknown, inactive, other workspace, or (transfer) the current one |
| 422 | `CHAT_AGENT_INVALID` | user is not a member of the workspace with `chat.agent`, or not enrolled |
| 503 | `CHAT_REALTIME_UNAVAILABLE` | realtime not configured |

## 2. Objects

```text
Inbox        {id, workspaceId, code, name, status: ACTIVE|INACTIVE}
WidgetSite   {id, workspaceId, inboxId, name, publicKey, allowedOrigins[], allowAnonymous, enabled}
Agent        {userId, status, maxConcurrent, activeCount, reservedCount, connected, inboxIds[]}
Conversation {id, workspaceId, inboxId, lifecycle: OPEN|CLOSED, handlingState: UNASSIGNED|QUEUED|OFFERED|HUMAN_ACTIVE,
              subject, lastMessageSeq, lastMessageAt, createdAt, closedAt,
              closeReason: CUSTOMER_CLOSED|AGENT_CLOSED|SUPERVISOR_CLOSED, myLastReadSeq, peerLastReadSeq, peerLastDeliveredSeq (the other side's cursors, 0 when none; a customer sees the highest of the agents'), version}
              staff responses add: customer {contactId, displayName}, assignedAgentUserId
Message      {id, conversationId, seq, senderType: CUSTOMER|AGENT, participantId, clientMessageId, body, createdAt}
MessagePage  {items: Message[] (always ascending seq), lastMessageSeq, hasMore}
ReadCursor   {conversationId, lastReadSeq}
QueueEntry   {id, conversationId, inboxId, status, queuedAt, attemptCount, subject, customerDisplayName}
Assignment   {id, workspaceId, inboxId, conversationId, queueEntryId, agentUserId,
              status: OFFERED|ACTIVE|DECLINED|EXPIRED|RELEASED|REVOKED, source: AUTO|MANUAL_PICK,
              offeredAt, offerExpiresAt, acceptedAt, releasedAt, subject, customerDisplayName}
```

`body`: 1..8192 UTF-8 bytes, not blank, no U+0000 (400). `clientMessageId`: client-made UUID. `subject`: at most
200 characters. Bodies are plain text; every client renders them as text, never HTML.

Messages query: no parameter returns the latest `limit`; `afterSeq=n` the next ones after n; `beforeSeq=n` the
ones just before n; both is 400. `hasMore` is true when more exist in the direction asked (older for the default).

## 3. Customer endpoints (`/api/v1/chat/widget`)

| Method and path | Request | Success | Idempotency / notes |
|---|---|---|---|
| `POST /bootstrap` | `{widgetKey, displayName?}` (max 80; ignored for signed-in) | 201 `{sessionToken, expiresAt, contactId, authenticated}` | see 3.1 |
| `POST /session/revoke` | none | 204 | revokes the presented session; realtime disconnected |
| `POST /conversations` | `{clientMessageId, body, subject?}` | 201 Conversation; 200 on replay | replay = same contact and `clientMessageId` as an earlier first message with equal body |
| `GET /conversations?limit&beforeId` | | 200 Conversation list, newest `lastMessageAt` first | contact's own only |
| `GET /conversations/{id}` | | 200 Conversation | |
| `GET /conversations/{id}/messages?beforeSeq\|afterSeq&limit` | | 200 MessagePage | |
| `POST /conversations/{id}/messages` | `{clientMessageId, body}` | 201 Message; 200 on replay | per (conversation, sender, clientMessageId); replay wins over CLOSED |
| `PUT /conversations/{id}/read-cursor` | `{lastReadSeq}` (>= 0) | 200 ReadCursor | monotonic: a lower value returns the stored one |
| `PUT /conversations/{id}/delivered-cursor` | `{lastDeliveredSeq}` (>= 0) | 200 `{conversationId, lastDeliveredSeq}` | like read-cursor; a read also raises delivered |
| `POST /conversations/{id}/typing` | `{typing}` | 204 | no write, no event; published to the assigned agent's channel only, best effort; closed or unassigned: 204, nothing sent |
| `POST /conversations/{id}/close` | none | 200 Conversation | closing a closed one returns it unchanged |
| `POST /realtime/token` | none | 200 `{token, expiresAt, channels[], endpoint}` | |

A committed message is durable when the response arrives; it says nothing about delivery or reading.

### 3.1 Session

- `widgetKey` = `<tenantId>.<UUID v7>`; configuration, not a secret. Keys made before UUID v7 (`<tenantId>.<43 base64url chars>`) still work.
- `sessionToken` = `<tenantId>.<43 base64url chars>` (256 random bits). Only its SHA-256 is stored. Lifetime
  `CHAT_SESSION_TTL` (24 h). No refresh endpoint.
- With a valid Keycloak token the contact is the one of that platform user in the site's workspace
  (`authenticated=true`); customers are never tenant members.
- Otherwise, with a still valid `X-Chat-Session` of the same site: the old session is revoked, and an anonymous
  contact keeps its identity under the new token. A signed-in contact's session does **not** carry over without
  the Keycloak token: the caller gets a new anonymous contact.
- Otherwise a new anonymous contact. Anonymous history is not merged into a signed-in contact.
- The client keeps the token in memory or `sessionStorage`.

## 4. Agent and supervisor endpoints

Tenant-wide (no workspace in the path):

| Method and path | Request | Success | Notes |
|---|---|---|---|
| `GET /agents/me` | | 200 Agent | |
| `PUT /agents/me/status` | `{status: AVAILABLE\|BUSY\|AWAY\|BREAK\|OFFLINE}` | 200 Agent | only AVAILABLE gets offers or may claim. An agent who lets two offers in a row run out (within 10 minutes) is set AWAY |
| `PUT /agents/me/sessions/{clientSessionId}` | none | 200 `{clientSessionId, leaseExpiresAt}` | heartbeat, every 15 s; lease 45 s; one per tab |
| `DELETE /agents/me/sessions/{clientSessionId}` | | 204 | marks DISCONNECTED; also 204 if unknown |
| `GET /agents/me/offers` | | 200 Assignment list, status OFFERED | only workspaces where the caller still has `chat.agent` |
| `GET /agents/me/conversations` | | 200 Conversation list with ACTIVE assignment to the caller | |
| `POST /agents/me/realtime/token` | none | 200 as for customers | |

Workspace (prefix `/workspaces/{workspaceId}`):

| Method and path | Need | Request | Success | Idempotency / notes |
|---|---|---|---|---|
| `GET /inboxes` | agent or configure | | 200 Inbox list | |
| `GET /inboxes/{inboxId}/queue?limit` | agent in that inbox, or supervise | | 200 QueueEntry list, WAITING, oldest first | |
| `POST /queue-entries/{entryId}/claim` | agent in the inbox | none | 200 Assignment ACTIVE, MANUAL_PICK | repeat by the same agent returns it, counts once |
| `POST /assignments/{id}/accept` | the offered agent | none | 200 Assignment ACTIVE | repeat returns it, counts once |
| `POST /assignments/{id}/decline` | the offered agent | none | 200 Assignment DECLINED | repeat returns it |
| `GET /conversations?lifecycle&inboxId&limit&beforeId` | supervise | | 200 Conversation list | |
| `GET /conversations/{id}` | agent | | 200 Conversation | any workspace agent may read the summary |
| `GET /conversations/{id}/messages` | current or former assignee, or supervise | | 200 MessagePage | others 404 |
| `POST /conversations/{id}/messages` | ACTIVE assignee | `{clientMessageId, body}` | 201 / 200 Message | supervisors do not post |
| `PUT /conversations/{id}/read-cursor` | current or former assignee | `{lastReadSeq}` | 200 ReadCursor | |
| `PUT /conversations/{id}/delivered-cursor` | current or former assignee | `{lastDeliveredSeq}` | 200 `{conversationId, lastDeliveredSeq}` | like read-cursor |
| `POST /conversations/{id}/typing` | ACTIVE assignee | `{typing}` | 204 | no write, no event; to the contact channel only, best effort; closed: 204, nothing sent |
| `POST /conversations/{id}/close` | ACTIVE assignee or supervise | none | 200 Conversation | closed: unchanged |
| `POST /conversations/{id}/transfer` | ACTIVE assignee or supervise | `{toInboxId}` | 200 Conversation, QUEUED | releases once; a former assignee repeating gets 403 |

`POST /agents/me/realtime/token` is 404 for a caller who is neither an enrolled agent nor a supervisor of a workspace with an inbox. A supervisor also gets the channel of every inbox in the workspaces they supervise (`queue.changed` only). Disabling an inbox membership that does
not exist is `404 CHAT_NOT_FOUND` and has no effect. An assignment of another agent is `404`. Transfer and close work when the assignee is offline (supervisor).

## 5. Admin setup (prefix `/workspaces/{workspaceId}`)

| Method and path | Need | Request | Success | Idempotency / notes |
|---|---|---|---|---|
| `POST /inboxes` | configure | `{code: ^[a-z0-9-]{2,40}$, name: 1..100}` | 201 Inbox; 200 if same code and name | |
| `PATCH /inboxes/{inboxId}` | configure | `{name?, status?}` | 200 Inbox | |
| `POST /widget-sites` | configure | `{inboxId, name, allowedOrigins[1..20], allowAnonymous}` | 201 WidgetSite | not idempotent; key made by the server |
| `GET /widget-sites` | configure | | 200 WidgetSite list | |
| `PATCH /widget-sites/{siteId}` | configure | `{name?, allowedOrigins?, allowAnonymous?, enabled?}` | 200 WidgetSite | |
| `PUT /agents/{userId}` | configure | `{maxConcurrent: 0..50}` | 200 Agent | create or update; lowering below occupancy is allowed |
| `GET /agents` | configure or supervise | | 200 Agent list (agents in this workspace's inboxes or members) | |
| `PUT /inboxes/{inboxId}/agents/{userId}` | configure | `{enabled}` | 200 Agent | agent must be enrolled and a workspace member |

Setup changes write no tenant audit event (gap). Origins are `scheme://host[:port]`, lower case, no path, no wildcard (400). Tenants, organizations, workspaces
and memberships are created with the existing platform APIs.

## 6. Realtime (Centrifugo)

- `endpoint` is `CENTRIFUGO_PUBLIC_URL` (local `ws://api.platform.localhost/connection/websocket`).
- `token`: HS256 JWT with `sub` (`contact:<contactId>` or `user:<userId>`), `iat`, `exp` (5 min) and `channels`.
  Subscriptions are server side from that claim: the client sends only `connect` and receives pushes. There are
  no client-chosen subscriptions.
- Channels: customer `chat:tenant:{tenantId}:contact:{contactId}`; agent `chat:tenant:{tenantId}:agent:{userId}`
  plus `chat:tenant:{tenantId}:inbox:{inboxId}` for each enabled inbox.
- One customer channel covers all their conversations and one agent channel all assignments, so no re-token is
  needed when a conversation or assignment starts. Reconnect (new token) before `exp` and after inbox changes.
- Publication (identifiers only, never text):
  `{eventId, type, conversationId, seq?, messageId?, inboxId?, assignmentId?}`.

| Event | Customer channel (`type`) | Agent channel (assignee) | Inbox channel |
|---|---|---|---|
| conversation.created | conversation.updated | - | queue.changed |
| message.created | message.created | message.created | - |
| queue.entry.created | conversation.updated | - | queue.changed |
| assignment.offered / declined / expired / revoked | - | same as event | queue.changed |
| assignment.accepted | conversation.updated | assignment.accepted | queue.changed |
| assignment.released | - | assignment.released | - |
| conversation.transferred | conversation.updated | conversation.transferred (old assignee) | queue.changed (both) |
| conversation.closed | conversation.updated | conversation.closed | queue.changed |
| receipt.updated (kind `read`/`delivered`, `seq`) | when an agent moved the cursor: receipt.updated | when the customer moved it: receipt.updated | - |

`receipt.updated` publication: `{eventId, type, conversationId, seq, kind}` (kind `read` or `delivered`); its event `data` also has `kind` and `by` (`customer`/`agent`, who moved the cursor). Typing is not an event: `{eventId, type:"typing", conversationId, typing}` is published straight to the peer channel, never stored, never on NATS.

Client rule, mandatory: dedupe by `eventId`; on connect and on every reconnect first refetch state over REST
(conversations or offers), then messages `afterSeq=<last seen>`; a gap in `seq` is repaired the same way.
Delivery is best effort; REST is the truth. A notification is given up after 40 deliveries (about 20 minutes) and counted in `chat.realtime.dropped`.

Revocation: session revoke disconnects the contact's sockets, and removing an agent from an inbox disconnects that
agent (code 4000, the client may reconnect with a new token; a 401/403 from the token route means stop). Setting a
whole inbox INACTIVE or disabling a widget site disconnects nobody: REST refuses at once, and a socket lasts at
most as long as its 5 minute token.

## 7. Events (NATS JetStream)

Stream `CHAT_EVENTS_V1`, subjects `chat.v1.>`, file storage, limits retention, max age 7 d, max 512 MB, duplicate
window 2 min, declared by platform-core. (A new name, so an old local `CHAT_EVENTS` stream on `chat.events.>` is
left alone.) `Nats-Msg-Id` = `eventId`. Consumer: durable pull `chat-realtime`, explicit ack, ack wait 30 s,
max deliver 10.

Subjects `chat.v1.<type>` with type: `conversation.created`, `conversation.transferred`, `conversation.closed`,
`message.created`, `receipt.updated`, `queue.entry.created`, `assignment.offered|accepted|declined|expired|released|revoked`.

```json
{"eventId":"uuid","eventType":"message.created","eventVersion":1,"tenantId":"uuid","workspaceId":"uuid",
 "aggregate":{"type":"conversation","id":"uuid","version":7},"occurredAt":"2026-12-15T10:00:00Z",
 "correlationId":"0af76519-16cd-43dd-8448-eb211c80319c",
 "data":{"conversationId":"uuid","inboxId":"uuid","contactId":"uuid","agentUserId":"uuid|null",
         "assignmentId":"uuid|null","queueEntryId":"uuid|null","fromInboxId":"uuid|null",
         "messageId":"uuid|null","seq":"number|null"}}
```

`data.agentUserId` is the offered or assigned agent when the event was committed. Delivery is at least once and
may be out of order across instances; consumers order by `seq` / `aggregate.version`. An event is `DEAD` in the
outbox after 30 failed publishes (see `RUNBOOK.md`).
