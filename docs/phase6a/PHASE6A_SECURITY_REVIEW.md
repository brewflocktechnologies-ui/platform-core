# Phase 6A independent review

Static review by an agent that did not write the code. **No Critical or High finding:** no way for a flag or request to grant an unpaid capability, no cross-tenant path, no context leak.

| # | Severity | Finding | Outcome |
|---|---|---|---|
| 1 | Medium | Unleash would start with empty, guessable tokens; an admin token existed everywhere | Fixed: refuses empty values; admin token only in the local overlay |
| 2 | Medium | The PowerShell bootstrap did not set the application's flag token | Fixed |
| 3 | Low | A failed switch-on of the human chat flag was silent on rerun | Fixed: the message says to switch it on |
| 4 | Low | A lapsed subscription could not be renewed through the API | Fixed; tested |
| 5 | Low | Missing tests: targeting, failed lookup, cross-tenant write, `me/capabilities` | Added |
| 6 | Low | Contract request bodies without required fields and enums | Fixed |

Fixes were checked by rerunning the tests, the persistence run and Bruno, not by a second review.

Residual: Unleash secrets live in `.env` files; on a server the console password is the only administrative control, behind a tunnel. A database made with the old values keeps its old admin token until it is deleted in the console.
