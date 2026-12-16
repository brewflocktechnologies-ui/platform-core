---
name: chat-allocation
description: Use when changing how chats are queued, offered, accepted, claimed, transferred or released, agent capacity or presence, or when investigating a double assignment or a wrong counter.
---

# Chat allocation

`chat/internal/assignment` and `chat/internal/workforce`. PostgreSQL is the only authority; nothing is kept in memory.

## Rules

- Lock order: queue entry, conversation, assignment, agent; `chat_pending_work` last. The per-transaction table is
  `docs/phase10/PHASE10TRANSACTIONLOCK_MATRIX.md`; a new concurrent operation gets a row there first.
- Offers go only to an `AVAILABLE` agent with a live session (45 s lease), enabled in the inbox, with free capacity:
  least loaded, then longest idle, the last decliner ranked last (`Dispatcher`). Queue is FIFO per inbox.
- Two offers in a row run out within 10 minutes: the agent is set `AWAY`. Presence alone does not mean somebody is there.
- Accepting an offer does not require `AVAILABLE`; claiming does.
- `active_count` and `reserved_count` change in the same transaction as the assignment. A mismatch is reported by
  `PresenceSweeper`, never repaired by the application (`docs/chat/DECISIONS.md`).
- Workers skip locked rows; a lost race is normal and the loser gets `ChatError`.

## Verify

```powershell
mvn verify "-Dit.test=ChatAssignmentIT,ChatRaceIT,ChatWorkforceIT"
node ../../INFRA/platform-infra/tests/chat-load/chat-load.mjs    # platform running
```
