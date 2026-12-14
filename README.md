# platform-core-service

> **Writes need a CSRF token.** Any `GET` sets the `XSRF-TOKEN` cookie; send its value in the `X-XSRF-TOKEN` header (with the cookie) on every POST, PUT, PATCH and DELETE, otherwise the answer is 403.

Core API of the multi-tenant support platform. Spring Boot 4.1, Java 25, PostgreSQL, optional GraalVM native image.

The service owns no infrastructure. The database (schema from `DB/platform-db`), the gateway and everything else run from `INFRA/platform-infra`.

## Run locally

Prerequisites: JDK 25, Maven, Docker.

```powershell
# 1. Database, gateway and shared services (once per boot)
cd E:\AGENTICAI-SUPPORT-PLATFORM\INFRA\platform-infra
docker compose up -d

# 2. This service
cd E:\AGENTICAI-SUPPORT-PLATFORM\BE\platform-core
Copy-Item .env.example .env      # first time only, then fill DB_PASSWORD and ADMIN_PASSWORD
mvn spring-boot:run -Plocal
```

| URL | What |
|---|---|
| http://api.platform.localhost/swagger-ui/index.html | Swagger UI |
| http://api.platform.localhost/v3/api-docs | OpenAPI spec |
| http://api.platform.localhost/actuator/health | Health (`/liveness`, `/readiness` below it) |
| http://api.platform.localhost/bootui | BootUI developer console (`-Plocal` only) |
| http://traefik.platform.localhost | Gateway dashboard |

The database user is `platform_app`, created by `DB/platform-db/deploy/ops/bootstrap/roles.sql`. `DB_PASSWORD` in `.env` must be the password given to that script.

To run the service as a container behind the same gateway instead: `docker compose up --build` (native image build, several minutes).

## Configuration

Everything environment-specific is an environment variable. Credentials have no default; the service does not start without them.

| Variable | Required | Default | Purpose |
|---|---|---|---|
| `DB_URL` | yes | | JDBC URL of the platform database |
| `DB_USER` | yes | | Database user (`platform_app`) |
| `DB_PASSWORD` | yes | | Its password |
| `ADMIN_PASSWORD` | yes | | Password of the user guarding non-public actuator endpoints |
| `ADMIN_USERNAME` | no | `admin` | That user's name |
| `PORT` | no | `8080` | HTTP port |
| `OIDC_ISSUER_URI` | yes | | Issuer exactly as in the token |
| `OIDC_JWKS_URI` | yes | | Where the signing keys are read |
| `DB_SCHEMA` | no | `platform` | Schema Hibernate maps to |
| `METRICS_PORT` | no | `0` (off) | Port where Prometheus reads `/actuator/prometheus` without a password; never route it |
| `METRICS_ADDRESS` | no | all | Address that port listens on |
| `TRACING_EXPORT_ENABLED` | no | `false` | Send traces over OTLP |
| `OTLP_TRACES_ENDPOINT` | when tracing | | OTLP/HTTP traces URL |
| `TRACING_SAMPLE_RATE` | no | `0.1` | Share of requests traced |
| `LOG_FILE` | no | none | Also write the log as ECS JSON to this file |

The `local` profile reads these from `.env` in the working directory. No other profile reads a file.

## Test

```powershell
mvn test                                   # unit tests
mvn test "-Dtest=SecurityConfigTest"       # one class
mvn clean verify                           # unit + *IT tests (needs Docker and ..\..\DB\platform-db)
```

To call the API by hand, open the `BRUNO` folder as a collection in [Bruno](https://www.usebruno.com) and pick the `Local Gateway` or `Local Direct` environment.

Coverage, SonarQube and Microcks are described in `CLAUDE.md`.

## Native image

```powershell
# JAVA_HOME must be a GraalVM 25 JDK
mvn clean -Pnative native:compile -DskipTests
.\target\platform-core-service.exe
```

The native binary takes the same environment variables; it does not read `.env`.

## Known state

Identity, tenancy, organizations and entitlements: `GET /api/v1/me`, tenant and plan administration under `/api/v1/tenants` (realm role `platform-admin`), and for members memberships, organizations, workspaces, capabilities and support mode. The contract is `docs/openapi.yaml`. No chat or AI runtime yet.

Signing in locally needs `docker compose --profile identity up -d` in `INFRA/platform-infra`; the `BRUNO` folder `Identity` does it end to end.
