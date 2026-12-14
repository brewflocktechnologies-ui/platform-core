# Organization and workspace review

`OrganizationIT` (8) and Bruno `Organization` (41/41, also after an application restart) pass: lifecycle of both, memberships, role scope (database constraint), explicit workspace access, the work item's critical access test, cascading revocation including from the tenant, revoke-versus-add race, cross-tenant and wrong-parent ids, closed suspended and archived places.

Limit: that a workspace member belongs to the organization is enforced by the application under the tenant lock, not by a database constraint.
