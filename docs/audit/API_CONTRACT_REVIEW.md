# API contract review

Contract: `docs/openapi.yaml`, 37 operations.

| Check | Result |
|---|---|
| Running application serves the same paths and methods | PASS, no difference |
| Parameters, request fields, success response fields | PASS (`TenancyIT`, extended in this work) |
| `$ref`s resolve | PASS (same test) |
| Authentication documented | bearer on every operation |
| Authorization documented | in operation summaries and `AUTHORIZATION_ARCHITECTURE.md` |
| Errors are RFC 9457; pagination, idempotency, validation | exercised by integration tests and Bruno |
| No entity returned | DTOs only |

Not checked: status codes against the contract, and validation with a dedicated OpenAPI validator (none installed; no dependency added).
