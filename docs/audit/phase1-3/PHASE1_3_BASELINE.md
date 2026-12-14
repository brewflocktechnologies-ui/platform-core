# Phases 1-3 baseline (PRODUCTOPS-10), 2026-12-14

Recorded from `main` of the three repositories plus the unmerged PRODUCTOPS-7 commits. Remediation started while the baseline was being collected (the dependency upgrade), so the "before" versions are kept here.

| Item | Value |
|---|---|
| Host | Windows 11; Rancher Desktop (Docker 29.9) at the start, Docker Desktop 4.102 (29.10.1, Compose 5.8.1) for the final runs |
| Java / Maven | 25.0.3 / 3.9.16 |
| platform-core | Spring Boot 4.1.2, Spring Modulith 2.1.1; modules `config`, `identity`; no Flyway at runtime |
| platform-db | 57 DDL and 7 DML migrations, 20 tables; Flyway 10.11.0 and pgjdbc 42.7.1 before this audit |
| Images | postgres 18.7, keycloak 26.8.2, traefik 3.8.2, valkey 9.2.2, seaweedfs 4.57, nats 2.15.3, centrifugo 6.10.5, openfga 1.23.1 |
| CI | platform-db only |
