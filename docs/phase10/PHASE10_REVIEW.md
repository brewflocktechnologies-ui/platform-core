# Phase 10 independent review (PRODUCTOPS-39)

2026-12-16. A reviewer agent that did not write the changes read the uncommitted diff of platform-core,
platform-agentweb, platform-widget and platform-infra as security and architecture reviewer (static reading, nothing
run). Fixes were made afterwards and verified by tests; **the fixes themselves were not reviewed again.**

Critical: none.

| # | Severity | Finding | State |
|---|---|---|---|
| 1 | High | An agent who left with the dashboard open stayed present and was offered every new chat first | fixed: two offers missed in a row within 10 minutes set the agent AWAY (`anAgentWhoLetsTwoOffersRunOutIsAway`) |
| 2 | Medium | Offers of another workspace appeared but could not be accepted; selecting a workspace without `chat.agent` stopped all offers | fixed: answered in the offer's workspace; the heartbeat stays for the tenant once enrolled |
| 3 | Medium | Sign-out and tenant switch did not end the presence session | fixed: ended before the BFF session and the tenant header change (unit test) |
| 4 | Medium | The k6 run could pass although a check never ran | fixed: thresholds count the history and watcher checks |
| 5 | Medium | A refused stream update would stop all publishing | fixed: logged, the stream is used with its old limits |
| 6 | Low | During a rolling deploy an old instance sets the consumer back to 10 deliveries, and drops go uncounted until a new one redeclares | open: restart one new instance after a rollout |
| 7 | Low | A supervisor of several hundred inboxes may get a token too large for Centrifugo's client message limit (estimated, not tested) | open |
| 8 | Low | With realtime down, a long-hidden tab's offer poll can be throttled while its worker heartbeat keeps it eligible | open; bounded by finding 1's rule |
| 9 | Low | The NATS persistence check passed when both readings were empty | fixed |

Checked by the reviewer without a finding: supervisor channels use the same permission test as the REST reads and
carry identifiers only; revocation applies at token refresh; no new visitor security, lock order or module boundary
problem; load scripts do not print or store tokens.
