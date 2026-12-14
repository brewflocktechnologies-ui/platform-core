# Remediation log (PRODUCTOPS-13)

| ID | Severity | Defect | Fix | Evidence |
|---|---|---|---|---|
| D1 | Medium | The runbook's cleanup command named a removed service, so it removed nothing | command corrected | read |
| D2 | Low | `CLAUDE.md` still announced OpenFGA and omitted the new module | updated | read |
| D3 | Low | A machine with the old profile keeps orphaned containers | ADR says `up -d --remove-orphans` | read |
| D4 | Low | Garbled header in `vendor-databases.sql` | rewritten | script re-run |
| D5 | - | Contract test ignored response fields | compares them | `TenancyIT` |
