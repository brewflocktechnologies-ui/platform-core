# Chat V1 security review

Independent review by a read-only agent that did not write the code, covering database and security/architecture:
**no Critical finding**.

| # | Severity | Finding | State |
|---|---|---|---|
| 1 | High | Regular expression backtracking on message text allows a denial of service | fixed |
| 2 | Medium | Anonymous visitors can flood a widget site | fixed; see open 1 and 2 for what stays unbounded |
| 3 | Medium | Centrifugo's allowed origins are static | fixed |
| 4 | Low | An agent can be disabled across workspaces | fixed |
| 5 | Low | A disconnect used a code after which the client does not reconnect | fixed |
| 6 | Low | The dispatcher could busy loop | fixed |

The reviewer's re-check found no new Critical or High finding and two points partly closed:

| Point | Closed by | Reviewed again |
|---|---|---|
| The dispatcher still looped for a suspended or chat-disabled tenant with waiting entries | `Dispatcher` treats it as blocked; `ChatPendingWorkIT.workOfAnUnavailableTenantIsNotDueAtOnce` | **no** |
| The anonymous open limit scanned without indexes | platform-db `V41.1` (visitor session by contact), `V42.1` (conversation by workspace and time) | **no** |

## Still open, accepted

| # | Severity | Finding |
|---|---|---|
| 1 | Medium | Contacts and sessions from bootstrap, messages per conversation and retention are unbounded |
| 2 | Medium | One attacker can use up a site's anonymous limit, so real visitors are refused |
