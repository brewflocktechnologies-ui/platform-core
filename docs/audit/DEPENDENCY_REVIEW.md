# Dependency review

Method: resolved runtime dependencies (`mvn dependency:list`, `gradle dependencies`) queried against api.osv.dev; only public package names and versions were sent.

| Repository | Packages | Before | After |
|---|---|---|---|
| platform-core | 157 | no known vulnerability | unchanged |
| platform-db | 11 then 7 | pgjdbc 42.7.1: 1 critical (CVE-2024-1597, needs `preferQueryMode=simple`, not used here) and 1 high (CVE-2026-42198); Jackson 2.15.2 through Flyway 10: several high | Flyway 13.14.0, pgjdbc 42.7.15: none |

Not tested: container images (no scanner installed), build-time and test-only dependencies.
