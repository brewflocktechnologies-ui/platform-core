# End-to-end verification, 2026-12-15

| Step | Result |
|---|---|
| Stack without OpenFGA; PostgreSQL, Keycloak, Traefik, Valkey, SeaweedFS healthy and persistent | PASS |
| Flyway verify; row-level security | PASS (platform-db `docs/audit`) |
| Native image built and started | PASS |
| Sign-in, identity, two tenants, organizations, workspaces, roles, allowed and denied operations, revocation | PASS (Bruno) |
| Restart of platform-core: data and behaviour kept | PASS |
| Spring Modulith verification | PASS |
| Logs: no token, no error; denial lines carry trace ids | PASS |
| Traces in Tempo | PASS |
| Metrics in Prometheus (application on the host): denials by reason, changes by type | PASS |
| Container logs in Loki | PASS |
| Host-process log file in Loki | arrives, but repeated many times (open, Medium) |
| Container metrics in local Prometheus | not scraped by design of the local overlay (open, Low) |
