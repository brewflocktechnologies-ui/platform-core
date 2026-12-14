# Phase 7 Bruno results (native image through the gateway)

| Folder | Requests | Assertions |
|---|---|---|
| Health and docs | 5/5 | 9/9 |
| Identity | 12/12 | 22/22 |
| Tenancy | 25/25 | 38/38 |
| Organization | 41/41 | 48/48 |
| Features | 27/27 | 45/45 |
| Identity blocked | 2/2 | 3/3 |

`Identity` needs a token that has really expired (15 minutes); `Identity blocked` needs the test user set to
`SUSPENDED` in the database, and back, because no API does that.
