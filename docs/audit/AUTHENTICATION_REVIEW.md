# Authentication and identity review

`IdentityIT` (7), `SecurityConfigTest`, `AccessTokenConfigTest` and Bruno `Identity` (12/12, blocked 2/2) pass on the native build: valid token 200; missing, expired, tampered, wrong realm, wrong audience, ID and malformed tokens 401; first and repeated sign-in give one user; concurrent first calls create one; suspended user 403; the response holds no claims. No token appears in logs.

Not exercised: MFA and session settings of Keycloak (local realm has none).
