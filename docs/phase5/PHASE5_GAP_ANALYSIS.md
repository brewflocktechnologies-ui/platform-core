# Phase 5 gap analysis

| Needed | Gap | Where |
|---|---|---|
| Ordinary organization member | role missing | platform-db |
| Organization admin manages its workspaces | permissions missing | platform-db |
| Organizations, workspaces, memberships, APIs | none | platform-core |
| Parent membership enforcement | the database ties memberships to the tenant only | platform-core, under the tenant lock |
| Tenant revocation reaching lower levels | no hook | platform-core: event from `tenancy` |
| Error handling shared by two modules | lived inside `tenancy` | platform-core: module `problem` |
