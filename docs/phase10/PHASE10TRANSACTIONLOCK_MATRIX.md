# Phase 10 transaction lock matrix (PRODUCTOPS-39)

The order the existing code takes row locks, read on 2026-12-16. Any new concurrent operation follows it.

**Order (`AssignmentStore.java`): queue entry, conversation, assignment, agent; `chat_pending_work` last.**

PW = rows of `chat_pending_work`. "skip" = `SKIP LOCKED`. Classes are under `chat/internal`.

| Transaction | Class | Locks, in order |
|---|---|---|
| Offer | `assignment/Dispatcher` | entry (skip), conversation, agent (skip), new assignment, PW(OFFER_EXPIRY, OUTBOX, PRESENCE) |
| Accept | `assignment/AssignmentService` | entry, conversation, assignment, agent, participant, PW(DISPATCH, OUTBOX, PRESENCE) |
| Decline | `assignment/AssignmentService` | entry, conversation, assignment, agent, PW(DISPATCH, OUTBOX) |
| Expiry (one per offer) | `assignment/OfferExpiry` | as decline; may set the already locked agent AWAY |
| Manual claim | `assignment/AssignmentService` | entry, conversation, agent, new assignment, participant, PW(DISPATCH, OUTBOX, PRESENCE) |
| Transfer | `conversation/CloseAndTransfer` | entry, conversation, assignment, agent, participant, new entry, PW(DISPATCH, OUTBOX) |
| Close | `conversation/CloseAndTransfer` | as transfer without the new entry |
| Revoke (agent gone) | `assignment/PresenceSweeper` | as transfer; an offer skips participant and new entry |
| Create conversation | `conversation/ConversationService` | visitor session, contact, new rows, PW(DISPATCH, OUTBOX) |
| Send message | `conversation/MessageService` | [session], conversation, message, outbox, PW(OUTBOX) |
| Read, delivered | `conversation/MessageService` | [session], cursor, outbox, PW(OUTBOX) |
| Heartbeat | `workforce/AgentService` | agent session, PW(DISPATCH, PRESENCE) |
| Set status | `workforce/AgentService` | agent, PW(DISPATCH) |
| Outbox claim, mark | `events/OutboxRelay` | outbox rows (claim skips) |
| Rearm | `events/Outbox` | one PW row |

Notes:
- Customer requests may first update `chat_visitor_session.last_seen_at` (`ChatScope`).
- `lockCurrent` re-reads after locking and restarts if the row changed; lock failures retry 3 times, then `BUSY`.
- No order inversion was found by reading. Executed proof is `ChatRaceIT`.
- The planned changes add no new concurrent write path. The app-wide heartbeat raises the number of heartbeat
  transactions (one per open tab every interval); they lock only the session row and PW.
