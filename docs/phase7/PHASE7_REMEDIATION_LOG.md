# Phase 7 remediation log

| Defect | Fix | Retest |
|---|---|---|
| High: no stage definition for the API or realm | `docker-compose.stage.yml`, `keycloak/realm-platform.json`, stage overlay and env example | merged config, realm import, compose checks, second review |
| Medium: sign-ins fail after a database restart | Keycloak pool validation setting | 3 of 10 refused before, 0 after |
| Medium: contract missed 41 statuses | `docs/openapi.yaml` | 358 responses, 0 deviations |

Open: findings 2 to 12 in the security report; metrics of the containerised app are not scraped locally;
response schemas are not validated.
