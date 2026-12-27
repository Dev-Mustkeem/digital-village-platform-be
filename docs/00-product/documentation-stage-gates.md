# Documentation Stage Gates

| Stage | Required documents | Exit condition |
|---|---|---|
| 0 - Baseline | Product overview, functional requirements, glossary, ADR register, traceability | Scope and domain decisions reviewed |
| 1 - Foundation | Architecture overview, module boundaries, local setup, environment variables, migration guide, API conventions | Clean local build and database migration |
| 2 - Identity and geography | ERD, data dictionary, [permission-scope matrix](../02-domain/identity-geography-permission-scope-matrix.md), auth sequence, geography API docs | Resolve applicable authorization decisions before implementation. Negative cross-scope tests pass before stage exit |
| 3 - Provider, service, assignment | Provider onboarding flow, service lifecycle, assignment state machine, API docs | Parent-child assignment tests pass |
| 4 - Asset and KPI definitions | Asset model, KPI schema, versioning rules, validation catalog, migration docs | Asset and KPI invariants tested |
| 5 - KPI ingestion | Provider integration guide, OpenAPI, idempotency contract, ingestion sequence, key rotation runbook | Duplicate and revoked-key tests pass |
| 6 - Citizen workflows | Appointment and grievance workflows, SLA rules, notification catalog, acceptance scripts | End-to-end citizen journeys pass |
| 7 - Hardening | Test report, security review, load test, deployment runbooks, monitoring | Release candidate passes release gates |
| 8 - Handover | System status, known issues, deferred backlog, onboarding guide, access checklist | New developer can run and change system |
