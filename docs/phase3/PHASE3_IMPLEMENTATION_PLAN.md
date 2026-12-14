# Phase 3 implementation plan and decisions

1. `spring-boot-starter-security-oauth2-resource-server`; a separate stateless filter chain for `/api/**`.
2. Module `identity`: `IdentityFacade` and `IdentityPrincipal` are its API; entities, repositories, provisioning and controller are in `identity.internal`.
3. Tests: security filter chains with MockMvc; `IdentityIT` on the real schema with a test signing key.
4. Bruno requests against the running stack; independent security review.

## Decisions

| Decision | Why |
|---|---|
| Issuer and key URL are separate settings | The issuer is the public name in the token; the keys are fetched from wherever Keycloak is reachable. Nothing is contacted at startup |
| Only `typ: Bearer` is accepted | An ID token has the same issuer and audience |
| Provisioned on the first `/me`, not on every request | Nothing else needs a user yet |
| Race handled by the unique constraint, then re-read | Holds across instances; no lock or in-process state |
| E-mail stored only when `email_verified` | An unverified address proves nothing about its owner |
| Name and e-mail not refreshed on later sign-ins | Not required; add with profile management |
| No roles or tenants read from the token | Authorization is a later phase |
| A non-active user gets 403, not 401 | The token is valid; the account is not |
