# OpenFGA removal report

**Status: removed.** Analysis: `OPENFGA_IMPACT_ANALYSIS.md`; infrastructure: `platform-infra/docs/audit/OPENFGA_INFRA_REMOVAL.md`.

`platform-core` never depended on it. Authorization that was spread over `tenancy` and `organization` now sits behind `AuthorizationService`. The 70 tests that existed before passed unchanged after the refactor, which is the evidence that behaviour did not change; 4 matrix tests were added. Data is kept.
