# Phase 10 definition of done (PRODUCTOPS-39)

2026-12-16, local platform, before the commits on `story/PRODUCTOPS-39`. Evidence: `PHASE10_VERIFICATION.md`, `PHASE10_REVIEW.md`.

| Criterion | State | Note |
|---|---|---|
| NATS JetStream and Centrifugo operational | MET | |
| Durable event delivery | MET | given-up pushes are now counted; REST recovers them |
| Realtime customer and agent messaging | MET | |
| Agent availability and presence | MET | missed offers now set AWAY |
| Persistent queues, capacity-aware allocation | MET | |
| Offer accept, decline, expiry; manual claim; transfer | MET | by tests and Bruno; only accept was clicked in a browser |
| No double assignment, no over-allocation | MET | |
| Tenant and workspace isolation | MET | |
| Reconnection restores missed messages | MET | |
| NATS or Centrifugo failure loses no committed message | MET | |
| Bruno regression, Spring Modulith verification | MET | |
| k6 load test | MET | spread arrivals; the burst test misses queue-to-offer p95 < 1 s (1453 ms) |
| Independent security review | MET DIFFERENTLY | by a separate agent, not a person; fixes not re-reviewed |
| No Critical or High finding open | MET | |

**Verdict: CONDITIONAL PASS, for the owner to accept.** Not releasable to a server until platform-core CI is green
(`PLATFORM_DB_TOKEN`), the stage overlay has been run once, and the owner has decided on the burst latency.
