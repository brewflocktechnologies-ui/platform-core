# Phase 6A plan and decisions

## Decided by the owner
| Question | Decision |
|---|---|
| Plan contents | Starter: human chat. Professional: + AI chat, AI handoff. Enterprise: + audit export, SAML |
| Assigning plans | Platform-admin API; a tenant that never subscribed is on Starter |
| `PAST_DUE` | keeps the plan's capabilities |
| Downloads | Unleash image and the two Java libraries approved |

## Decided during design
| Decision | Why |
|---|---|
| Own OpenFeature provider over the official SDK | the community one is alpha |
| "Never subscribed is Starter" is resolved when reading, not written as rows | covers existing and new tenants without a data migration under RLS |
| Any subscription row ends the default | a cancelled tenant must not fall back to Starter |
| A tenant override wins over the plan, but only while a subscription runs | an ended subscription grants nothing |
| Flag names `capability.<name>`; a flag never fetched: human chat on, everything else off | the core product survives a cold start without Unleash |
| The SDK keeps the last fetched flags (also on disk) | an outage changes nothing |
| Support modes are checked against entitlements, not rollout | rollout is temporary; a stored mode that the plan lost is reported as not usable |
| Member endpoints under `/api/v1/tenants/{id}` are verified by membership; the subscription endpoint stays platform-admin | the work item's paths share the admin prefix |
| Stage: no gateway route to Unleash | administration through a tunnel |
