# Phase 7 infrastructure report

- From empty volumes: `up-local.sh --all` succeeded; `verify-local.sh` 38/38, `--persistence` 43/43.
- Compose: local and stage configurations valid; local publishes only on 127.0.0.1; stage only 80 and 443.
- Application container: non-root (1001), not privileged, no published port.
- Metrics, logs (Loki, all services) and traces (Tempo) arrive. No metric label holds an id or address.
- Gap: the containerised app is not scraped locally (documented in platform-infra), so `TargetDown` and
  `ApiUnavailable` fire while it runs that way.
- Fixed: after a database restart Keycloak refused 3 of 10 sign-ins; with
  `QUARKUS_DATASOURCE_JDBC_FOREGROUND_VALIDATION_INTERVAL=1S`, none. It is a Quarkus setting, not a Keycloak
  option: check it again on each Keycloak upgrade.
- Stage: not deployed. The new realm was imported into a throwaway Keycloak (client, role, no users).
