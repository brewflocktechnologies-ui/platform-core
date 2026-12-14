---
name: keycloak-jwt-security
description: Use when changing token validation, Keycloak settings, the /api filter chain or identity provisioning in platform-core, when a valid-looking token gets 401, or before declaring an authentication change done.
---

# Keycloak access tokens in platform-core

This service validates tokens; it never issues them and never handles passwords.

## Where it lives

- `config/SecurityConfig.restApiSecurityChain`: the `/api/**` chain and its JSON 401/403.
- `config/AccessTokenConfig`: rejects ID and refresh tokens (`typ`).
- `application.properties`: `OIDC_ISSUER_URI`, `OIDC_JWKS_URI`; the audience is fixed to `platform-core`.
- `identity`: issuer and subject to platform user.
- Realm, client and audience mapper: `INFRA\platform-infra\keycloak`, not this repo.

## Rules

- Key users on issuer and subject, never on e-mail or username.
- Never log a token, an `Authorization` header or claims; errors are constant strings.
- Do not read tenant, role or permission from the token until the authorization phase decides how.
- A new public path is opened in `SecurityConfig` on purpose; everything else stays denied.

## A token is rejected

The `WWW-Authenticate` response header names the failed check.

| Says | Look at |
|---|---|
| `iss` claim is not valid | `OIDC_ISSUER_URI` must equal the token's `iss` exactly (public host name) |
| `aud` claim is not valid | the client's audience mapper in the realm |
| `typ` claim is not valid | an ID or refresh token was sent |
| signature / no matching key | `OIDC_JWKS_URI` points at another Keycloak or realm |
| expired | token lifespan is 15 minutes; clock skew allowance is 60 s |

## Before done

`mvn clean verify` (`IdentityIT` must run, not skip), Bruno folder `Identity`, and `docker compose build app` if entities or JSON types changed.
