# Phase 7 API contract report

- The served specification matches `docs/openapi.yaml` in operations, parameters and body fields (`TenancyIT`).
- The running API returned 41 operation and status combinations the contract did not declare (400, 403, 404).
  All were added. 358 responses afterwards: 0 undeclared statuses, every error a problem detail.
- Security scheme: bearer; `401` comes from it rather than from each operation.
- Idempotency: ten identical tenant creations made one tenant. Pagination: covered by integration tests.
- Versioning: the `/api/v1` prefix; no second version exists.
- Not done: response bodies are not validated against their schemas (types, required fields).
